# -*- coding: utf-8 -*-
"""成绩查询服务（FastAPI）。

设计要点：
  * 自签不透明会话令牌，不复用论坛 JWT——两者凭据语义不同，
    且论坛前端收到 401 会自动登出，耦合会导致超星会话过期把人踢出论坛。
  * 学期列表与单学期成绩分开，前端点到哪个学期才拉哪个（懒加载）。
  * 每个学期结果缓存 10 分钟；成功结果另存磁盘快照，
    超星不可用时回落快照并在响应里标记 offline，避免演示时白屏。
  * 凭据（超星 cookie + shelf token）默认只驻留内存。开启 GRADE_PERSIST_CREDENTIAL
    后可落盘复用，用于跳过滑块验证码——滑块只在 CAS 密码登录时需要。
    密码永不落盘。

模块结构（自上而下）：
  1. 常量与环境变量：TTL、缓存时长、快照/凭据目录；
  2. GradeSession + SESSIONS：进程内会话表，键是自签 UUID；
  3. 错误出口 fail / error_response，会话校验 require_session；
  4. 快照与凭据两组文件读写（快照含成绩，凭据含 cookie，分别存放）；
  5. shelf token 的可用性判断、续期与「失败重试一次」包装；
  6. 路由：health / login / saved / resume / logout / me / terms / term。

已知边界：单进程内存态，多 worker 部署（uvicorn --workers>1）会导致会话落到不同进程而互相看不到；
本服务按单实例演示设计，不要开多进程。
"""
import json
import os
import threading
import time
import uuid
from dataclasses import dataclass, field
from pathlib import Path

from fastapi import Body, FastAPI, Header, Query
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import JSONResponse

import chaoxing
from chaoxing import ChaoxingError

# 会话闲置多久失效（秒），滑动过期；默认 7200 = 2 小时，调大等于放宽安全边界
SESSION_TTL = int(os.getenv("GRADE_SESSION_TTL", "7200"))
# 单学期成绩的内存缓存时长（秒），默认 10 分钟；成绩刚公布时前端用 refresh=1 绕过
TERM_CACHE_TTL = int(os.getenv("GRADE_CACHE_TTL", "600"))
# 滑块识别换图重试上限：ddddocr 单次命中率约六成，8 次后失败概率已很低
CAPTCHA_ATTEMPTS = int(os.getenv("GRADE_CAPTCHA_ATTEMPTS", "8"))
# 以本文件所在目录为基准，避免受启动时工作目录影响（systemd / IDE 启动的 cwd 不一样）
BASE_DIR = Path(__file__).parent
# 成绩快照目录：超星不可用时用它兜底，可用 GRADE_SNAPSHOT_DIR 指到别处
SNAPSHOT_DIR = Path(os.getenv("GRADE_SNAPSHOT_DIR", str(BASE_DIR / "snapshots")))
# 凭据目录：只在开启持久化后才会被写入，已在 .gitignore 里
CREDENTIAL_DIR = Path(os.getenv("GRADE_CREDENTIAL_DIR", str(BASE_DIR / ".credentials")))
# 仅当显式开启时才把凭据落盘，默认关闭
PERSIST_CREDENTIAL = os.getenv("GRADE_PERSIST_CREDENTIAL", "0").lower() in ("1", "true", "yes", "on")
# shelf token 临期多久算不可用
TOKEN_SKEW_SECONDS = 300

# FastAPI 应用实例；标题与版本号会出现在 /docs 页面上，方便答辩演示时自证版本
app = FastAPI(title="成绩查询服务", version="1.1.0")
# 挂 CORS：生产上前端走 Vite 的 /grade 代理属同源，这里放开 "*" 只为直连 8000 调试方便
app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],  # 任意来源；公网部署必须收紧成具体前端域名
    allow_methods=["*"],  # 方法不单独限制，路由声明了才可达
    allow_headers=["*"],  # 必须放行 X-Grade-Session，否则前端所有请求都卡在预检
)

# 登录串行锁：滑块识别是 CPU 密集的 onnx 推理，并发登录既抢 CPU 又更容易识别失败
_login_lock = threading.Lock()


@dataclass
# dataclass 只省样板代码；不用 frozen，因为 shelf_token / http 会在续期时被替换
class GradeSession:
    """一个已登录会话的服务端状态。

    由 build_session 创建并登记进 SESSIONS，键是对外暴露的自签 UUID。
    会话里同时握着 cookie 与 shelf token，属于敏感数据：只在内存和受控目录流转，
    不写日志、不进响应体（响应只回 token 与 student 展示信息）。
    """

    # 对外会话令牌（uuid4().hex），前端存 sessionStorage，随 X-Grade-Session 头回传
    token: str
    # 学生展示信息：studentId / name / uid，来源于 shelf token 的 JWT claims
    student: dict
    # 门户登录后的 cookie 字典，是换 shelf token 与续期的唯一凭据
    cookies: dict
    # 书架 JWT，有效期约 24h，拉学期列表与成绩都要带
    shelf_token: str
    # 创建时间戳，仅用于排查，不参与过期判定
    created_at: float
    # 最后使用时间戳，滑动过期的基准
    last_used: float
    # requests.Session（透传自 chaoxing.shelf_session），带鉴权头并复用 TCP 连接
    http: object
    # 单学期结果缓存：term -> (写入时间戳, 响应 payload)，避免同一学期反复打上游
    cache: dict = field(default_factory=dict)

    # 刷新最后使用时间；require_session 每次校验通过后调用，实现滑动过期
    def touch(self):
        # 直接覆盖时间戳，无返回值
        self.last_used = time.time()

    # 判断会话是否闲置超时；返回 True 时调用方应把该会话从 SESSIONS 摘掉
    def expired(self):
        # 用「当前 - 最后使用」而非创建时间比较，用户一直在用就不会中途掉线
        return time.time() - self.last_used > SESSION_TTL


# 全局会话表：键是自签 UUID；进程重启即全部丢失，单机演示可接受
SESSIONS = {}


# 统一错误出口：把业务错误码翻成 HTTP 状态 + {code, message} 结构，前端按 code 分支
def fail(status, code, message):
    # 不用 HTTPException：它返回 {"detail": ...}，与前端约定的 code/message 字段对不上
    return JSONResponse(status_code=status, content={"code": code, "message": message})


# 把 chaoxing.ChaoxingError 映射成合适状态码：认证类 401，上游类 502
def error_response(exc):
    # 映射表：401 让前端清会话回登录页；502/503 只提示「稍后再试」，不能顺手登出
    mapping = {
        # 认证类：前端收到 401 就清掉 gradeSession 回登录页，绝不提示「稍后再试」
        "BAD_CREDENTIALS": 401,
        "SESSION_REQUIRED": 401,
        "SESSION_EXPIRED": 401,
        "SAVED_SESSION_INVALID": 401,
        # 滑块：识别率约六成，重试到上限才报错；这是上游能力问题，502/503 让用户自己再点一次
        "CAPTCHA_FAILED": 502,
        "CAPTCHA_UNAVAILABLE": 503,
        # 超星改版信号：落到这四个码说明页面结构或接口口径变了，需要有人跟进改代码
        "LOGIN_PAGE_CHANGED": 502,
        "LOGIN_REJECTED": 502,
        "SHELF_TOKEN_FAILED": 502,
        "UPSTREAM_BAD_RESPONSE": 502,
    }
    # 未登记的错误码一律按 502 处理：宁可让前端提示上游异常，也不要把内部错误伪装成 200
    return fail(mapping.get(exc.code, 502), exc.code, exc.message)


# 校验请求头里的会话令牌并返回 GradeSession；失败抛 ChaoxingError 交路由层转 JSON
def require_session(value):
    # 空令牌说明前端没带 X-Grade-Session，按「需要登录」处理而不是「已过期」
    if not value:
        raise ChaoxingError("SESSION_REQUIRED", "缺少会话令牌，请先登录")
    # 字典查找 O(1)；None 与已过期的会话走同一个分支
    session = SESSIONS.get(value)
    if session is None or session.expired():
        # 顺手摘掉过期项，防止 SESSIONS 被陈旧会话慢慢撑大
        SESSIONS.pop(value, None)
        raise ChaoxingError("SESSION_EXPIRED", "登录状态已过期，请重新登录")
    # 校验通过即刷新活跃时间，本次请求算一次「使用」
    session.touch()
    return session


# 把学号/学期串里的非字母数字字符剔掉，防止拼路径时出现 ../ 之类的目录穿越
def safe_name(value):
    # isalnum() 覆盖中文与 ASCII；额外保留 -_ 是为兼容 "2025-2026-1" 这种学期写法
    return "".join(ch for ch in str(value) if ch.isalnum() or ch in "-_")


# --------------------------------------------------------------------------
# 快照：只有成绩，不含任何凭据
# --------------------------------------------------------------------------
# 快照路径：<SNAPSHOT_DIR>/<学号>/<学期>.json，两级都过 safe_name 消毒
def snapshot_path(student_id, term):
    # 学号单独一层目录，便于按人删除或整体拷贝给演示机
    return SNAPSHOT_DIR / safe_name(student_id) / (safe_name(term) + ".json")


# 保存一次成功查询的结果，供上游不可用时兜底
def save_snapshot(student_id, payload):
    # 整段包 try：快照只是兜底通道，写失败不能影响本次查询的返回
    try:
        path = snapshot_path(student_id, payload["term"])
        # 首次运行目录不存在，parents=True 一并建出「学号」这一层
        path.parent.mkdir(parents=True, exist_ok=True)
        # ensure_ascii=False 让中文课程名保持可读，方便直接翻文件排查
        path.write_text(json.dumps(payload, ensure_ascii=False), encoding="utf-8")
    except OSError:
        # 磁盘满 / 无权限都静默放过，最多是丢一次兜底能力
        pass


# 读取指定学期的快照；不存在或损坏返回 None
def load_snapshot(student_id, term):
    try:
        path = snapshot_path(student_id, term)
        # 先判存在，避免 read_text 抛 FileNotFoundError 进异常分支
        if path.exists():
            data = json.loads(path.read_text(encoding="utf-8"))
            # 打上 offline 标记：前端据此显示「离线快照」，不把旧数据当实时结果
            data["offline"] = True
            return data
    except (OSError, ValueError):
        # 文件损坏 / 半截 JSON 一律当没有快照，让上层走正常错误响应
        pass
    # 兜底返回 None，调用方判断后再报错
    return None


# --------------------------------------------------------------------------
# 凭据持久化（默认关闭）
# --------------------------------------------------------------------------
# 凭据文件路径：<CREDENTIAL_DIR>/<学号>.json
def credential_path(student_id):
    # 学号做 safe_name，避免把用户输入直接拼进文件系统路径
    return CREDENTIAL_DIR / (safe_name(student_id) + ".json")


# 落盘超星凭据，供下次冷启动免滑块恢复会话
def save_credentials(student_id, cookies, shelf_token):
    """落盘超星凭据。仅保存 cookie 与 shelf token，永不保存密码。"""
    # 开关没开就整段跳过：默认配置下磁盘上不会出现任何凭据
    if not PERSIST_CREDENTIAL:
        return
    try:
        # 目录可能不存在（首次写入），parents=True 一并创建
        CREDENTIAL_DIR.mkdir(parents=True, exist_ok=True)
        path = credential_path(student_id)
        # savedAt 仅供人工判断这份凭据放多久了，代码不据此判定过期
        path.write_text(json.dumps({
            "studentId": student_id,
            "cookies": cookies,
            "shelfToken": shelf_token,
            "savedAt": int(time.time()),
        }, ensure_ascii=False), encoding="utf-8")
        try:
            # 收紧到 0600：同机其他用户读不到 cookie；部分文件系统不支持 chmod，失败可忽略
            os.chmod(path, 0o600)
        except OSError:
            pass
    except OSError:
        # 磁盘满 / 无权限静默失败：凭据只是加速通道，不能因此让登录失败
        pass


# 读回磁盘凭据；开关关闭、文件不存在、字段不全都返回 None
def load_credentials(student_id):
    # 开关关闭时连目录都不碰，保证默认配置零落盘
    if not PERSIST_CREDENTIAL:
        return None
    try:
        path = credential_path(student_id)
        # 先判存在，正常分支不靠异常控制流程
        if not path.exists():
            return None
        data = json.loads(path.read_text(encoding="utf-8"))
        # 两个关键字段缺任一个都当不可用，防止半截文件把后续请求带崩
        if data.get("cookies") and data.get("shelfToken"):
            return data
    except (OSError, ValueError):
        # 读失败与 JSON 损坏同样处理：视作没有凭据
        pass
    # 走到这里表示不可用
    return None


# 删除落盘凭据；missing_ok 让「本来就没有」也算成功，登出接口可无脑调用
def clear_credentials(student_id):
    try:
        # missing_ok=True 避免文件不存在时抛 FileNotFoundError
        credential_path(student_id).unlink(missing_ok=True)
    except OSError:
        # 权限问题等也不阻断登出流程
        pass


# 判断 shelf token 是否还能用（只解 payload 判断 exp，不验证签名）
def shelf_token_usable(token):
    """shelf token 是 JWT，只有 24 小时有效期，临期即视为不可用。"""
    # 空 token 直接判死，后面 decode 也只会返回 None
    if not token:
        return False
    # 只解 payload 不验签：本服务只需知道过期时间，签名有效性由上游负责
    payload = chaoxing.decode_jwt_payload(token)
    if not payload:
        return False
    # 取过期声明；exp 是 Unix 秒
    exp = payload.get("exp")
    # 没有 exp 声明说明格式与预期不符，按乐观处理（真过期时上游 401，有重试兜底）
    if not exp:
        return True
    try:
        # 预留 5 分钟余量：等真正用到时 token 可能刚好在这一分钟内失效
        return time.time() < float(exp) - TOKEN_SKEW_SECONDS
    except (TypeError, ValueError):
        # exp 不是数字（脏数据）时保守判为不可用，宁可多走一次续期
        return False


# 用现有 cookie 重新换 shelf token，并同步替换 HTTP 会话与磁盘副本
def refresh_shelf_token(session):
    # 换 token 失败会抛异常，是否降级由 with_shelf_retry 的调用方决定
    session.shelf_token = chaoxing.get_shelf_token(session.cookies)
    # 必须重建 session：旧对象的请求头里烤着上一个 token，改字段不会生效
    session.http = chaoxing.shelf_session(session.cookies, session.shelf_token)
    # 回写磁盘（若开启持久化），下次冷启动还能免滑块
    save_credentials(session.student["studentId"], session.cookies, session.shelf_token)


# 执行依赖 shelf token 的调用，失败时续期一次再重试
def with_shelf_retry(session, action):
    """执行带 shelf token 的调用；失败时续期一次再重试。

    shelf token 只有 24 小时，且证书可能被服务端提前失效，
    所有依赖它的调用都必须走这条路径，否则会出现
    “学期列表拉不出来但成绩能拉出来”这类不一致现象。
    """
    try:
        # 第一次尝试；成功就直接返回，省掉续期开销
        return action()
    except Exception:
        # 不区分失败原因（401 / 超时 / 页面改版）都先续期再试，成本远低于让用户重新登录
        refresh_shelf_token(session)
        # 第二次仍失败就把异常抛给调用方，由路由层决定回落快照还是报 502
        return action()


# 用上游凭据创建并登记一个 GradeSession，返回新建对象
def build_session(student_id, cookies, shelf_token, claims=None):
    # claims 可能是 None（磁盘凭据里没存），统一成空字典，后面 .get 才安全
    claims = claims or {}
    # 自签 UUID 作对外令牌：与论坛 JWT 完全隔离，超星会话过期不会把人踢出论坛
    token = uuid.uuid4().hex
    # 创建与最后使用取同一时刻，滑动过期从此刻算起
    now = time.time()
    # 先构造再登记：字典赋值本身就是原子的，不需要额外加锁
    SESSIONS[token] = GradeSession(
        token=token,
        # 姓名三级兜底：claims.username -> claims.name -> 学号本身
        student={"studentId": student_id,
                 "name": claims.get("username") or claims.get("name") or student_id,
                 "uid": claims.get("uid")},
        cookies=cookies,
        shelf_token=shelf_token,
        created_at=now,
        last_used=now,
        # 每会话一个 requests.Session：复用 TCP 连接，避免每次拉成绩都重新握手
        http=chaoxing.shelf_session(cookies, shelf_token),
    )
    # 返回登记后的对象，调用方继续往里写展示字段
    return SESSIONS[token]


# 按学号在内存会话表里找第一个未过期会话
def find_live_session(student_id):
    # 线性扫描：会话量是演示级（个位数），没必要再维护一张学号索引
    for session in SESSIONS.values():
        # 学号相同且未超时才算命中；同号多会话取先遇到的（通常是最新登录的那个）
        if session.student.get("studentId") == student_id and not session.expired():
            return session
    # 未命中返回 None，调用方据此回落到磁盘凭据
    return None


# 清理所有过期会话
def prune_sessions():
    # 先构造 key 列表再删：边遍历 dict 边改它会抛 RuntimeError
    for key in [k for k, v in SESSIONS.items() if v.expired()]:
        SESSIONS.pop(key, None)


# 尝试免滑块恢复会话：内存会话 -> 磁盘凭据（必要时用 cookie 续期 shelf token）
def try_resume(student_id):
    """尝试免滑块恢复：内存会话 -> 磁盘凭据（必要时用 cookie 续期 shelf token）。

    返回 GradeSession，失败返回 None。密码在这条路径上完全用不到。
    """
    # 先看内存有没有同学号的有效会话，有就直接复用，连磁盘都不碰
    live = find_live_session(student_id)
    if live:
        return live

    # 内存没有再看磁盘凭据；持久化开关关闭时 load_credentials 恒返回 None
    saved = load_credentials(student_id)
    if not saved:
        return None

    # 取出 cookie 与 shelf token；两者齐全已由 load_credentials 保证
    cookies = saved["cookies"]
    token = saved["shelfToken"]
    if shelf_token_usable(token):
        # 未临期：直接建会话；claims 可能为空，交给 build_session 兜底
        return build_session(student_id, cookies, token, saved.get("claims") or {})

    # shelf token 过期，但门户 cookie 可能仍有效 —— 这条路不需要滑块
    try:
        # 用 cookie 换新 token；cookie 也过期时上游会抛 ChaoxingError
        fresh = chaoxing.get_shelf_token(cookies)
    except Exception:
        # 换不到就放弃恢复，让调用方回落密码登录（唯一需要滑块的路径）
        return None
    # 续期成功后立即回写，下次冷启动还能继续免滑块
    save_credentials(student_id, cookies, fresh)
    # 用新 token 建会话；claims 仍然可能为空，后续 login 分支会用真名覆盖
    return build_session(student_id, cookies, fresh, saved.get("claims") or {})


# --------------------------------------------------------------------------
# 接口
# --------------------------------------------------------------------------
@app.get("/grade/api/health")
# 健康检查：不校验会话，只回报依赖是否就绪，供启动脚本与前端探活
def health():
    try:
        # 延迟导入：ddddocr 依赖 onnxruntime，缺失时服务仍应能起（只是过不了滑块）
        import ddddocr  # noqa: F401
        # 能导入就说明 OCR 可用，登录流程不会卡在识别这一步
        ocr_ready = True
    except ImportError:
        # 缺依赖也只降级不报错，健康检查照样 200
        ocr_ready = False
    # sessions 是当前内存会话数，排查「会话为什么丢了」时可直接观察
    return {"ok": True, "ddddocr": ocr_ready, "sessions": len(SESSIONS),
            "persistCredential": PERSIST_CREDENTIAL}


# 极简请求体包装：把 dict 取值、去空白、类型兜底收成一处，避免每个路由重复判断
class Req:
    # 入参为 Body 解析出的 dict；None 时退化成空字典，后续 .get 永远安全
    def __init__(self, data):
        self._data = data or {}

    # 取字符串字段：非字符串（数字 / None / 对象）一律当空串，防止 .strip() 抛异常
    def text(self, key):
        # 先取原值再判类型，不做隐式 str() 转换，避免把 123 当成合法学号
        value = self._data.get(key)
        # 是字符串才 strip，否则给空串，与「没填」等价
        return value.strip() if isinstance(value, str) else ""


@app.post("/grade/api/login")
# 登录入口：优先用已保存凭据免滑块恢复，失败才真正走 CAS 密码 + 滑块
def login(payload: dict = Body(...)):
    # 统一走 Req 包装，这里不再写 None / 类型判断
    req = Req(payload)
    # 学号必填：为空直接 400，不浪费一次上游请求
    student_id = req.text("studentId")
    # 密码也在校验学号之后才取；只在内存待着，不写日志不落盘
    password = req.text("password")
    if not student_id:
        return fail(400, "BAD_REQUEST", "请填写学号")

    # 借每次登录顺手清理过期会话，省掉独立的定时清理任务
    prune_sessions()

    # 有可用凭据就不必再过滑块；滑块只在 CAS 密码登录这一步需要
    resumed = try_resume(student_id)
    if resumed:
        # 恢复成功：只回自签 token 与展示信息，不回显任何 cookie
        return {"token": resumed.token, "student": resumed.student,
                "expiresIn": SESSION_TTL, "resumed": True}

    # 到这里说明既无内存会话也无可用凭据，必须走密码登录
    if not password:
        return fail(400, "BAD_REQUEST", "请填写密码")

    try:
        # 全局锁串行化整个登录：滑块识别吃满 CPU，并发登录既慢又更容易识别失败
        with _login_lock:
            login_result = chaoxing.login(student_id, password, CAPTCHA_ATTEMPTS)
        # 登录成功先拿门户 cookie，再用它换书架 JWT —— 两步都会抛 ChaoxingError
        cookies = login_result["cookies"]
        shelf_token = chaoxing.get_shelf_token(cookies)
    except ChaoxingError as exc:
        # 业务错误（密码错 / 滑块失败 / 页面改版）按映射表给出明确状态码
        return error_response(exc)
    except Exception as exc:
        # 网络或超时等未知异常统一 504，截断到 120 字防止把整段堆栈回给前端
        return fail(504, "UPSTREAM_UNAVAILABLE", "无法连接超星服务：" + str(exc)[:120])

    # 从 CAS 返回的 token 里解出学生姓名 / uid，用作会话展示信息
    claims = chaoxing.decode_jwt_payload(login_result["token"])
    # 先落盘（若开启）再建会话，保证会话一建立就能走免滑块路径
    save_credentials(student_id, cookies, shelf_token)
    # 建会话并登记进 SESSIONS
    session = build_session(student_id, cookies, shelf_token, claims)
    # 用真名覆盖 build_session 的兜底值；claims 里没有 username 时退回学号
    session.student["name"] = claims.get("username") or student_id
    # resumed=False 明确告诉前端「这次真的走了密码登录」
    return {"token": session.token, "student": session.student,
            "expiresIn": SESSION_TTL, "resumed": False}


@app.get("/grade/api/saved")
# 查询「是否有可恢复会话」，只给布尔值供前端决定要不要显示「继续上次会话」
def saved_state(studentId: str = Query(default="")):
    """仅用于前端判断是否展示“继续上次会话”入口。

    只返回布尔值，不泄露任何凭据内容；开关关闭时恒为 false。
    """
    # 开关关闭或没传学号：一律回答没有，连磁盘都不碰
    if not PERSIST_CREDENTIAL or not studentId.strip():
        return {"available": False, "persistCredential": PERSIST_CREDENTIAL}
    # 只回布尔：即使有凭据也不泄露内容，前端拿不到任何可用的上游 token
    return {"available": load_credentials(studentId.strip()) is not None,
            "persistCredential": PERSIST_CREDENTIAL}


@app.post("/grade/api/resume")
# 免滑块恢复：只用已保存凭据，绝不触发密码登录
def resume(payload: dict = Body(...)):
    """仅用已保存的凭据恢复会话，绝不触发密码登录与滑块。"""
    # 复用 Req 取值，保持与 login 一致的容错行为
    req = Req(payload)
    # 学号是恢复会话的唯一键，缺了无法查凭据
    student_id = req.text("studentId")
    if not student_id:
        return fail(400, "BAD_REQUEST", "请提供学号")
    # 走与 login 相同的恢复逻辑，保证两条入口行为一致
    session = try_resume(student_id)
    if not session:
        # 恢复失败给 401 + SAVED_SESSION_INVALID，前端据此提示改用学号密码登录
        return error_response(ChaoxingError(
            "SAVED_SESSION_INVALID", "没有可用的已保存会话，请使用学号密码登录"))
    # 成功：回新 token（旧 token 若还在内存里会靠过期自然回收）
    return {"token": session.token, "student": session.student,
            "expiresIn": SESSION_TTL, "resumed": True}


@app.post("/grade/api/logout")
# 登出：删内存会话，并顺手清掉落盘凭据
def logout(x_grade_session: str = Header(default="")):
    # pop 语义：令牌不存在也返回成功，登出接口保持幂等，前端不必判空
    session = SESSIONS.pop(x_grade_session or "", None)
    if session:
        # 明确退出时同时清除落盘凭据，避免“点了退出但凭据还在”
        clear_credentials(session.student.get("studentId"))
    # 无论有没有会话都回 ok，避免前端因 404 卡在退出流程
    return {"ok": True}


@app.get("/grade/api/me")
# 查当前会话：前端进成绩页时先打这个确认登录态还在
def me(x_grade_session: str = Header(default="")):
    try:
        # 先验会话，缺失 / 过期都走统一错误出口
        session = require_session(x_grade_session)
    except ChaoxingError as exc:
        return error_response(exc)
    # expiresIn 按滑动过期算剩余秒数，供前端决定何时提示续期
    return {"student": session.student,
            "expiresIn": int(SESSION_TTL - (time.time() - session.last_used))}


@app.get("/grade/api/terms")
# 拉学期列表：成绩页左侧学期下拉的数据源，懒加载的第一跳
def terms(x_grade_session: str = Header(default="")):
    try:
        # 会话校验失败直接返回 401，不进上游请求
        session = require_session(x_grade_session)
    except ChaoxingError as exc:
        return error_response(exc)
    try:
        # 用 with_shelf_retry 包住：shelf token 可能被上游提前失效，失败会自动续期重试一次
        current, term_list = with_shelf_retry(
            session, lambda: chaoxing.fetch_terms(session.http))
    except ChaoxingError as exc:
        # 上游业务错误（未登录 / 页面改版）交给映射表
        return error_response(exc)
    except Exception as exc:
        # 学期列表没有快照可回落，只能报 504 让前端提示重试
        return fail(504, "UPSTREAM_UNAVAILABLE", "获取学期列表失败：" + str(exc)[:120])
    # current 是上游判定的当前学期，前端默认选中它
    return {"current": current, "terms": term_list, "student": session.student}


@app.get("/grade/api/term")
# 拉单个学期成绩：先查内存缓存，再打上游，失败回落磁盘快照
def term_detail(term: str = Query(...), refresh: bool = Query(default=False),
                x_grade_session: str = Header(default="")):
    try:
        # 会话无效时直接 401，避免带着空 token 去打上游
        session = require_session(x_grade_session)
    except ChaoxingError as exc:
        return error_response(exc)

    # refresh=1 时跳过缓存，用于刚公布成绩后强制重新取数
    cached = session.cache.get(term)
    if not refresh and cached and time.time() - cached[0] < TERM_CACHE_TTL:
        # cached=True 让前端区分「本次新拉」与「命中缓存」，便于提示数据新鲜度
        return dict(cached[1], cached=True)

    try:
        # 成绩接口同样依赖 shelf token，续期一次再重试能覆盖大部分 401
        payload = with_shelf_retry(
            session, lambda: chaoxing.fetch_term(session.http, term))
    except ChaoxingError as exc:
        # 上游明确报错时优先回落快照：演示现场宁可给旧数据也别白屏
        snapshot = load_snapshot(session.student["studentId"], term)
        if snapshot:
            # snapshot 里已带 offline=True，前端据此显示离线角标
            return dict(snapshot, cached=True)
        return error_response(exc)
    except Exception as exc:
        # 网络 / 解析异常同样回落快照，没有快照才报 504
        snapshot = load_snapshot(session.student["studentId"], term)
        if snapshot:
            return dict(snapshot, cached=True)
        return fail(504, "UPSTREAM_UNAVAILABLE", "成绩获取失败：" + str(exc)[:120])

    # fetchedAt 让前端能显示“更新于几点”，避免缓存状态不透明
    payload = dict(payload, cached=False, offline=False, fetchedAt=int(time.time()))
    # 缓存整份 payload（含空结果），空学期也缓存，避免反复打上游
    session.cache[term] = (time.time(), payload)
    # 空结果不写快照：否则上游抽风返回空时会把之前的好快照覆盖掉
    if not payload["empty"]:
        save_snapshot(session.student["studentId"], payload)
    # 返回给前端；cached=False、offline=False 表示这是刚拉的实时数据
    return payload
