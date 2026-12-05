# -*- coding: utf-8 -*-
"""超星（czlgj）登录与成绩查询客户端。

移植自 py2 工作区的 login_full.py / score.py，做了三处改造：
  1. 凭据由调用方传入，不再硬编码学号密码；
  2. 去掉命令行交互（原脚本识别失败会让人手输滑块坐标），失败直接抛错；
  3. 返回结构化数据，不在库层打印日志。

三个域三套凭据，互不相同，这是整条链路最容易踩坑的地方：
  czlgjcas.chaoxing.com     SESSION / TGC     走登录流程
  czlgj.hall.chaoxing.com   cookie token(JWT) 并且接口还需 Authorization: Bearer <同一个JWT>
  shelf.chaoxing.com        另一个 JWT       放在 token 请求头
"""
import base64
import hashlib
import io
import json
import re
import time
import uuid
from urllib.parse import quote, urljoin

import requests

# ---------- 三个站点的根地址 ----------
# 登录链路横跨 CAS、门户、书架三个域名，任何一个常量写错都会表现成「404 / 401」这类
# 看不出因果的错误，排查顺序永远是「先核对常量，再怀疑 Cookie」。
CAS = "https://czlgjcas.chaoxing.com"
# 门户的 CAS 回调地址：登录成功后必须跳回这里才算拿到 hall 域的登录态，
# redirect 参数（门户个人中心）编码后才会被服务端原样带回，删掉就只能停在 CAS 首页。
SERVICE = "https://czlgj.hall.chaoxing.com/pedestal/auth/cas/login?redirect=%2Fpersonal-center"
# 门户域：换 cookie token、查 userInfo 都在这里，和 CAS 域不是同一套 Cookie。
PORTAL = "https://czlgj.hall.chaoxing.com"
# 书架（成绩）域：真正的成绩接口挂在这边，凭据是另行换取的第二个 JWT。
SHELF = "https://shelf.chaoxing.com"

# ---------- 滑块验证码参数 ----------
# captchaId 是超星前端硬编码的公开 ID，salt 直接复用它——
# 超星自己算 token 时就是用 captchaId 当盐，换别的值服务端一定判非法。
CAPTCHA_ID = "qDG21VMg9qS5Rcok4cfpnHGnpf5LhcAv"
SALT = CAPTCHA_ID
# 只支持滑块类型；点选（click）走的是另一套接口和坐标格式，本模块没有实现。
CAPTCHA_TYPE = "slide"
# token 有效期 5 分钟（毫秒），服务端会把「过期时间戳」拼进 token 尾部一起校验。
TOKEN_TTL_MS = 300000
# 验证码是独立域名，CAS 域的 Cookie 对它完全无效，必须单独带齐参数。
CAPTCHA_BASE = "https://captcha.chaoxing.com"

# 取图接口的 Referer 必须带尾斜杠，否则实测通过率从 2/4 掉到 0/4
CAPTCHA_REFERER = (
    "https://czlgjcas.chaoxing.com/cas/login?service=https%3A%2F%2Fczlgj.hall."
    "chaoxing.com%2Fpedestal%2Fauth%2Fcas%2Flogin%3Fredirect%3D%252F"
)

# 伪装成桌面 Chrome：超星按 UA 返回不同版本的登录页，移动端页面里没有 execution
# 隐藏域，用 requests 默认 UA 则直接被 403，所以每个请求都要显式带它。
UA = ("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
      "(KHTML, like Gecko) Chrome/152.0.0.0 Safari/537.36")

# ---------- OAuth 换 token 的应用凭据 ----------
# 这两项是超星网页里公开可见的前端凭据（不是本项目的密钥），集中放顶部便于随超星改版
# 一次性更新，别让它们散落到函数中间。
APP_ID = "22910f122f074a31ae77209a3b4a7f62"
APP_KEY = "1I3Uh3Th0Q78vrF8"
# wfLogin 的固定查询串：roleType=2 表示「学生」身份，key=scoreQueryStudentMobile 指定
# 进的是成绩查询应用，wfwEnc / mappIdEnc 是书架门户的应用指纹。
# 这些值随超星前端版本变化，全部失效时要重新抓包，而不是在本项目里改逻辑。
WFLOGIN_FIXED = (
    "key=scoreQueryStudentMobile&roleType=2&wfw_token=jkx6UjC8VBYKlYIEf__bW"
    "&fidEnc=3eb5c6fa7fea8e1b&uid=0&mappId=19225394&formid=&roleid=&rolename=&topMenu="
    # 以上两段是「查谁、用什么身份查」；下面三段是书架门户的应用指纹，三段必须成套替换
    "&mappIdEnc=9c42468bb4033c6155b1eeccd57ab1ac"
    "&wfwEnc=4FFF6EC8AB68E6B5F86CE5C08129539A"
    # appId/appKey 引用顶部常量，同一串凭据不在这里再抄一遍
    "&appId=" + APP_ID + "&appKey=" + APP_KEY
)


class ChaoxingError(Exception):
    """带业务码的异常，便于接口层区分状态。"""

    # code 的取值集合是接口层与旧代码的契约：CAPTCHA_UNAVAILABLE / CAPTCHA_FAILED /
    # LOGIN_PAGE_CHANGED / BAD_CREDENTIALS / LOGIN_REJECTED / SHELF_TOKEN_FAILED /
    # UPSTREAM_BAD_RESPONSE。app.py 只按 code 决定 HTTP 状态码和给前端的提示文案，
    # 不再解析异常文本，所以新增错误必须从上面挑一个，不要临时造新字符串。
    # 业务码还承担「谁来背锅」的划分：CAPTCHA_* 是识别问题，BAD_CREDENTIALS 是用户输入
    # 问题，UPSTREAM_* 是超星侧问题，三者在演示时的话术完全不同。

    def __init__(self, code, message):
        # 先让 Exception 收下 message，str(exc) 才有内容，日志里不会出现空异常
        super().__init__(message)
        # 业务码单独存字段：调用方靠它判断「是账号错了还是超星挂了」
        self.code = code
        # 原始消息另存一份，避免调用方通过 args[0] 取值时踩到格式差异
        self.message = message


def md5(value):
    # 统一的 32 位小写十六进制摘要：登录密码、验证码 token、iv 全都要这个形态，
    # 换成大写或 bytes 摘要，服务端一律判签名错。
    # str() 兜一层是因为调用方偶尔直接传 int（毫秒时间戳），而 md5 只吃 bytes。
    return hashlib.md5(str(value).encode("utf-8")).hexdigest()


def parse_jsonp(text):
    """解析 JSONP 响应，不要用字符串切片取字段。"""
    # 验证码接口返回的是 cx_captcha_function({...}) 这种包裹，先定位第一个 { 和最后一个 }，
    # 把函数名和结尾分号丢掉，中间就是合法 JSON；直接用 json.loads 会因前缀而报错。
    # 用 index/rindex 而不是正则：JSON 最外层花括号一定成对出现在首尾，这样不会误伤
    # 字符串值里出现的花括号。
    return json.loads(text[text.index("{"): text.rindex("}") + 1])


def login_url():
    """service 必须 URL 编码，裸写服务端认不出。"""
    # safe="" 表示连 / : ? 也一起编码，服务端比对的是整串编码结果，保留任何一个字符都会
    # 被当成非法 service 而跳回错误页。
    return CAS + "/cas/login?service=" + quote(SERVICE, safe="")


def login_domain():
    """domain 参数必须用【未编码】的原始 URL，否则报“未获取到即将跳转的系统”。"""
    # 注意这里是唯一需要「不编码」的地方：pwdLoginCheck / saveDomain 的 domain 字段
    # 要的是人类可读的原始 URL，和 login_url() 里的参数正好相反，两者不能互换。
    return CAS + "/cas/login?service=" + SERVICE


def piece_width(piece_bytes):
    """从切片图的 alpha 通道量出实际宽度。"""
    # numpy / PIL 只有这一个函数用到，放到函数内导入：成绩服务是常驻进程，
    # 没必要在启动时就为「量一张小图的宽度」多加载几十 MB。
    import numpy as np
    from PIL import Image
    # 切片图是带透明通道的 PNG，必须转 RGBA 才能读到 alpha；转 L 模式会丢掉边缘信息
    arr = np.array(Image.open(io.BytesIO(piece_bytes)).convert("RGBA"))
    # 按列取 alpha 的最大值，>0 说明该列至少有一个不透明像素，得到切片实际占用的列号
    cols = np.where(arr[:, :, 3].max(axis=0) > 0)[0]
    # 首尾列相减才是真实宽度：切片周围常带透明留白，直接用图片宽度会让偏移量偏大，
    # 滑块必然对不上缺口。
    return int(cols.max() - cols.min() + 1)


# 取一张新滑块图所需的全套参数都在这里生成：captchaKey、token、iv 三者由服务端按
# 同一套规则重算校验，任何一项复用上一次的值都会被判「请求已过期」。
def fetch_challenge(session, server_time):
    """取一张新滑块图，返回 (切片bytes, 背景bytes, token, iv)。"""
    # key 必须每次重新随机：md5(服务端时间 + UUID)，复用旧 key 服务端会认为这张图
    # 已经被消费过，直接返回失败。
    key = md5(str(server_time) + str(uuid.uuid4()))
    # token 由「三段哈希 : 过期时间戳」拼成，前段把 salt / 类型 / key 一起滚一遍；
    # 服务端按同样规则重算并比对，少拼一段或顺序颠倒都会被判非法 token。
    tok = "{}:{}".format(md5(str(server_time) + SALT + CAPTCHA_TYPE + key),
                         server_time + TOKEN_TTL_MS)
    # iv 名字像加密向量，实际只是每张图的随机扰动因子，同样走 md5 保证字符集与长度合法
    iv = md5(SALT + CAPTCHA_TYPE + str(int(time.time() * 1000)) + str(uuid.uuid4()))
    # callback 固定 cx_captcha_function，服务端按它包裹 JSONP；_ 是防缓存的毫秒时间戳；
    # referer 必须和实际登录页一致（尾斜杠见 CAPTCHA_REFERER 上的说明）。
    text = session.get(
        CAPTCHA_BASE + "/captcha/get/verification/image",
        params={"callback": "cx_captcha_function", "captchaId": CAPTCHA_ID,
                "type": CAPTCHA_TYPE, "version": "1.1.20", "captchaKey": key,
                "token": tok, "referer": CAPTCHA_REFERER, "iv": iv,
                "_": int(time.time() * 1000)},
        timeout=15).text
    # 响应是 JSONP 包裹，统一走 parse_jsonp 剥壳，避免每个调用点各写一遍切片
    data = parse_jsonp(text)
    # imageVerificationVo 里除两张图外还带一个新签的 token，提交时必须原样带回
    vo = data["imageVerificationVo"]
    # 切片（缺口形状）与背景是两张独立的图，都从 CDN 直链下载；用 .content 取原始字节
    # 交给 ddddocr，转成文本就毁了。
    piece = session.get(vo["cutoutImage"], timeout=15).content
    background = session.get(vo["shadeImage"], timeout=15).content
    # 返回的 token 是服务端这次签发的，和入参 tok 不是同一个值，不能拿错
    return piece, background, data["token"], iv


# 把识别出的 x 坐标提交给验证码服务端校验，返回原始结果（含 result / msg / extraData）。
# 成功时 extraData 里才有 validate，失败只有 msg，所以判断必须在调用方做。
def submit_captcha(session, token, iv, x):
    text = session.get(
        CAPTCHA_BASE + "/captcha/check/verification/result",
        params={"callback": "cx_captcha_function", "captchaId": CAPTCHA_ID,
                "type": CAPTCHA_TYPE, "token": token,
                # textClickArr 是超星前端的「点选结果」数组，滑块只需一个 x。separators
                # 去掉空格：服务端按紧凑 JSON 比对，多一个空格就会被判格式错。
                # max(x, 0) 是把负坐标夹到 0，负值提交上去只会换来一次白跑的失败。
                "textClickArr": json.dumps([{"x": int(max(x, 0))}], separators=(",", ":")),
                # 点选验证码才用 coordinate，这里字段不能缺，传空数组占位
                "coordinate": "[]", "runEnv": "10", "version": "1.1.20",
                # t=a 是超星前端写死的类型标记；iv 必须与取图时同一个，否则解密对不上
                "t": "a", "iv": iv, "_": int(time.time() * 1000)},
        timeout=15).text
    # 结果同样被 JSONP 包裹，剥壳后由调用方判 result / msg
    return parse_jsonp(text)


# 滑块识别是整个登录链路最不稳定的一环，所以单独抽成函数并自己管重试：
# 单次成功率实测约 60%，失败大多是「图太糊 / 切片有噪点」，换一张图通常就能过，
# 因此重试策略是「重新取图」而不是「同一张图换个坐标再试」。
def solve_slider(session, server_time, attempts):
    """ddddocr 识别滑块。成功返回 validate 字符串，全部失败抛 CAPTCHA_FAILED。

    实测单次成功率约 60%，所以必须换图重试。
    坐标公式：x = ddddocr 返回值 - 切片宽/2
      服务端要的是缺口中心，ddddocr 给的是左边缘，差的正是半个切片宽。
    """
    # ddddocr 依赖 onnxruntime，是整套依赖里最重的一个，只在真要识别时导入；
    # 装不上要转成业务码 CAPTCHA_UNAVAILABLE，让接口层回可读提示而不是 500 堆栈。
    try:
        import ddddocr
    except ImportError as exc:
        raise ChaoxingError("CAPTCHA_UNAVAILABLE",
                            "服务端未安装 ddddocr，无法自动识别滑块") from exc

    # det/ocr 关掉是只做「模板匹配」，开着会多跑一次文字检测、白白变慢；
    # show_ad=False 防止它在 stdout 打广告词，否则 uvicorn 日志会被污染。
    ocr = ddddocr.DdddOcr(det=False, ocr=False, show_ad=False)
    last_message = ""
    # 每次重试都重新取图：同一张图重复提交只会被服务端认定「已消费」而直接失败
    for attempt in range(1, attempts + 1):
        piece, background, token, iv = fetch_challenge(session, server_time)
        # slide_match 返回的 target[0] 是缺口左边缘的 x（相对背景图）
        left = int(ocr.slide_match(piece, background, simple_target=True)["target"][0])
        # 量出切片自身的宽度，用来把「左边缘」换算成服务端要的「中心」
        width = piece_width(piece)
        # 服务端校验的是缺口中心坐标，偏移半个切片宽；夹到 0 是为了避免识别偏差
        # 产生负坐标——负值提交必失败，还会浪费一次尝试机会。
        x = max(left - width // 2, 0)
        result = submit_captcha(session, token, iv, x)
        # 必须用 is True 严格判断：服务端偶尔回字符串 "true" 或整数 1，
        # 宽松判断会把「其实没通过」的情形当成功，后面换 token 时才炸得莫名其妙。
        if result.get("result") is True:
            # extraData 是二次编码的 JSON 字符串，里面才有后续登录要用的 validate
            return json.loads(result["extraData"])["validate"]
        # 记下最后一次的失败原因，重试到上限后拼进异常里方便定位（是坐标偏了还是被风控）
        last_message = str(result.get("msg") or "")
        # 连发太快会触发风控，让服务端直接返回「请求过于频繁」，所以每次失败稍作停顿
        time.sleep(0.35)
    # 全部尝试失败：把次数和最后一次的服务端提示一起抛出，前端能区分「网络问题」和「识别不出来」
    raise ChaoxingError("CAPTCHA_FAILED",
                        "滑块自动识别未通过（已尝试 " + str(attempts) + " 次）"
                        + ("：" + last_message if last_message else ""))


# 完整的 CAS 登录流程，顺序不能打乱：
#   1. 打开登录页拿 execution（一次性令牌，缺了服务端直接拒绝表单）
#   2. 过滑块拿 validate
#   3. pwdLoginCheck 用「MD5 后的密码」换 CasPWDLoginToken
#   4. 补三个附属接口（getTimes / saveDomain / checkTwoFactorTrigger），跳过就会缺登录态
#   5. 正式提交表单，手动跟随最多 6 跳，直到门户种下 token Cookie
#   6. 用 Bearer 调 userInfo 确认登录态，才算真正成功
def login(username, password, captcha_attempts=8):
    """完整 CAS 登录，返回门户 cookie 字典。"""
    # 整个流程必须共用一个 Session：CAS 的 SESSION、TGC 都是靠 Cookie 串联的，
    # 换成每次新建 requests.get 会在第二步就丢登录态。
    session = requests.Session()
    session.headers.update({"User-Agent": UA,
                            "Accept-Language": "zh-CN,zh;q=0.9,en;q=0.8"})
    # 两个 service 变体：请求用编码版，表单里的 domain 用原始版（见两个函数的注释）
    url = login_url()
    domain = login_domain()

    # 取登录页 HTML，Referer 给 CAS 根路径，否则部分节点会返回风控页
    page = session.get(url, timeout=20, headers={"Referer": CAS + "/"}).text
    # execution 是 Spring Security 的 CSRF 一次性令牌，藏在隐藏域里，每打开一次页面变一次
    match = re.search(r'name=["\']execution["\']\s+value=["\']([^"\']+)', page)
    # 找不到说明页面结构变了（超星改版或被风控重定向），必须显式报错，
    # 否则后面提交表单会得到一句毫无信息量的 403。
    if not match:
        raise ChaoxingError("LOGIN_PAGE_CHANGED",
                            "登录页里没找到 execution 字段，页面结构可能已变化")
    execution = match.group(1)

    # 后续所有请求都算「从登录页发起的」，Referer 统一钉成 CAS 根，避免被当成外链请求
    session.headers["Referer"] = CAS + "/"
    # get/conf 只为拿服务端时间 t：滑块 token 里的过期时间戳要基于它算，
    # 用本地时间会因为机器时钟偏差导致 token 立即过期。
    conf = parse_jsonp(session.get(
        CAPTCHA_BASE + "/captcha/get/conf",
        params={"callback": "cx_captcha_function", "captchaId": CAPTCHA_ID,
                "_": int(time.time() * 1000)},
        timeout=15).text)
    # 过滑块，拿到 validate；重试次数由调用方传入（默认 8，可通过环境变量调整）
    validate = solve_slider(session, conf["t"], captcha_attempts)

    # 超星前端提交的是 MD5 后的密码，明文传上去服务端一定判错
    hashed = md5(password)
    # 这组头是超星前端的 XHR 特征，缺 X-Requested-With 会被当成普通页面请求处理；
    # Origin 必须与 CAS 同源，否则跨域校验不过。
    xhr = {"X-Requested-With": "XMLHttpRequest", "Referer": url, "Origin": CAS}

    # 预登录校验：密码正确才会返回 result=1 和凭证 token，相当于「先验密码，再走表单」，
    # 这样密码错的时候不用浪费一次滑块（滑块在成功一次后就会失效）。
    check = session.post(CAS + "/cas/pwdLoginCheck",
                         data={"username": username, "password": hashed,
                               "domain": domain, "validate": validate},
                         headers=xhr, timeout=20).json()
    # 只要 result 不是 1 就按「账号或密码错误」处理，msg 截前 80 字够定位问题，
    # 太长会把 HTML 报错页整段塞进提示里。
    if check.get("result") != 1:
        raise ChaoxingError("BAD_CREDENTIALS",
                            "学号或密码不正确：" + str(check.get("msg") or "")[:80])
    # msg 里装的就是 CasPWDLoginToken，正式表单要用它填 validate 字段
    cas_token = check["msg"]

    # 以下三个接口不产生返回值，但漏调会导致后面的表单提交被判「非法登录来源」：
    # getTimes 登记登录次数，saveDomain 绑定学号与门户域，checkTwoFactorTrigger 触发
    # 校方的二次认证判定（本校未启用，所以这里只发请求不看结果）。
    session.get(CAS + "/cas/getTimes", params={"username": username},
                headers=xhr, timeout=20)      # ① 登记登录次数
    session.post(CAS + "/cas/saveDomain",
                 data={"xgh": username, "domain": domain, "remarks": cas_token,
                       "status": 1},
                 headers=xhr, timeout=20)     # ② 绑定学号与门户域
    session.post(CAS + "/cas/checkTwoFactorTrigger",
                 data={"username": username, "password": hashed, "domain": domain},
                 headers=xhr, timeout=20)     # ③ 二次认证判定（本校未启用）

    # 正式登录表单：字段顺序与值都照抄超星前端，多一个少一个都会 400
    form = {
        # execution 必须还是打开登录页时那个，中间任何一次刷新都会作废
        "execution": execution,
        "_eventId": "submit",
        # 地理位置与认证类型留空 / 固定为 1，超星用它区分「校内 IP 免密」和「账密登录」
        "geolocation": "",
        "authType": "1",
        "time": "1",
        "username": username,
        "password": hashed,
        "validate": cas_token,   # 这里放的是 CasPWDLoginToken，不是滑块 validate
        "rememberMe": "true",
    }
    # allow_redirects=False 是关键：登录成功是一个 302 + Set-Cookie，让 requests 自动
    # 跟随反而会把跳转链吃掉，拿不到我们要手动处理的门户登录态。
    resp = session.post(url, data=form, timeout=25, allow_redirects=False, headers={
        "User-Agent": UA,          # 必须与抓登录页时同一个 UA，换 UA 会被判「非法登录来源」
        "Content-Type": "application/x-www-form-urlencoded",
        "Origin": CAS,
        "Referer": url,            # 必须是刚打开的那个登录页地址，超星按它校验表单来源
        "Accept": "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
        "Upgrade-Insecure-Requests": "1",
        # 下面四项是浏览器点「提交」时自带的，缺任意一项都可能被风控拦下
        "Sec-Fetch-Site": "same-origin",
        "Sec-Fetch-Mode": "navigate",
        "Sec-Fetch-User": "?1",
        "Sec-Fetch-Dest": "document",
    })
    # 登录成功只会是 3xx；200 说明被退回登录页（凭证或滑块有问题），
    # 其它状态码多是风控或服务端故障，统一按「登录被拒绝」上报。
    if resp.status_code not in (301, 302, 303):
        raise ChaoxingError("LOGIN_REJECTED",
                            "登录未通过（HTTP " + str(resp.status_code) + "）")

    # 第一跳地址是门户的 CAS 回调，必须继续跟，token Cookie 是在后续跳转里种下的
    location = resp.headers.get("Location")
    if not location:
        raise ChaoxingError("LOGIN_REJECTED", "登录响应没有跳转地址")

    current = location
    hops = 0
    # 最多跟 6 跳就停：正常链路是 3 跳左右，再多说明进了重定向环，
    # 死循环等超时没有任何意义，不如直接报「没拿到登录态」。
    while current and hops < 6:
        hops += 1
        # 相对跳转（以 / 开头）要补成门户的绝对地址，否则 requests 会拿 CAS 域去拼，
        # 直接 404。
        if current.startswith("/"):
            current = urljoin(PORTAL, current)
        # 每一跳都手动跟、不自动跳，是为了能逐跳拿到 Location，判断链路是否已到门户
        hop = session.get(current, timeout=25, allow_redirects=False,
                          headers={"User-Agent": UA, "Referer": url})
        current = hop.headers.get("Location")

    # 门户登录态的实体是 hall 域的 token Cookie（一个 JWT），后续所有门户请求都靠它
    portal_token = session.cookies.get("token")
    # 跳转链走完仍然没有 token，说明某一步被服务端判定失效，只能整体失败
    if not portal_token:
        raise ChaoxingError("LOGIN_REJECTED", "未拿到门户登录态 token")

    # userInfo 是「登录是否真的成功」的最终确认：Cookie 齐了不代表服务端认，
    # 这里要求 Authorization 头带同一个 JWT——门户接口同时认 Cookie 和 Bearer。
    info = session.get(PORTAL + "/pedestal/auth/userInfo", timeout=25,
                       headers={"Authorization": "Bearer " + portal_token,
                                "Referer": PORTAL + "/personal-center",
                                "Accept": "*/*"})
    # 被风控或登录态失效时返回的是 HTML 登录页，json() 会抛 ValueError，这里吞掉并当成空
    try:
        payload = info.json()
    except ValueError:
        payload = {}
    # 只有 success 明确为 True 才算登录成功；不能用「有 payload」判断，
    # 因为失败时也会返回一段带 success=false 的 JSON。
    if payload.get("success") is not True:
        raise ChaoxingError("LOGIN_REJECTED", "门户接口未确认登录态")

    # 两种凭据都返回：cookies 用于换 shelf token，token 用于门户侧的 Bearer 调用
    return {"cookies": {c.name: c.value for c in session.cookies},
            "token": portal_token}


# shelf token 是 JWT，payload 段是 base64url 编码的 JSON。这里只做「能不能解出字段」的
# 粗校验，不验签——签名密钥在超星手里，客户端验不了；能解出 payload 就说明格式没坏。
def decode_jwt_payload(token):
    # JWT 由 header.payload.signature 三段组成，取中间那段
    try:
        part = token.split(".")[1]
        # base64url 去掉了填充位，解码前要按 4 的倍数补 =，否则会抛 binascii.Error；
        # -len(part) % 4 正好算出需要补几个。
        return json.loads(base64.urlsafe_b64decode(part + "=" * (-len(part) % 4)))
    # 格式不对就当解析失败返回空字典：调用方只关心「有没有 payload」，
    # 不需要区分是缺段、编码错还是 JSON 坏。
    except Exception:
        return {}


# 用途单一：判断换回来的 shelf token 是不是一个「结构完整的 JWT」。
# 换成 bool(解码结果) 就够了——payload 能解出来即视为有效，解不出就是空字典。
def verify_shelf_token(token):
    return bool(decode_jwt_payload(token))


# 拿到门户 Cookie 后，还要再走一趟 OAuth 授权链换取 shelf 域专属的 JWT，
# 因为成绩接口只认这套凭据（门户那个 token 传过去是 401）。
# 流程固定两步：先请求 authorize 拿到 302，再跟到 wfLogin 从 Location 里抠出 token。
def get_shelf_token(cookies):
    """用门户 cookie 走 OAuth 跳转链换 shelf 域的 token。"""
    # 新开 Session 而不是复用登录那个：这次要带的是门户 Cookie，
    # 且 Referer 必须指向门户，混用会让 OAuth 判定来源不合法。
    session = requests.Session()
    session.headers.update({"User-Agent": UA, "Referer": PORTAL + "/"})
    session.cookies.update(cookies)

    # redirect_uri 指向书架的 wfLogin，后面拼上固定的应用参数（roleType=2 学生身份等）
    redirect_uri = SHELF + "/api/login/wfLogin?" + WFLOGIN_FIXED
    # 授权地址在 auth.chaoxing.com，scope=snsapi_base 表示静默授权（不弹确认页）；
    # redirect_uri 里本身带一层 query，必须整体编码，否则内层 & 会把外层参数截断。
    url = ("https://auth.chaoxing.com/connect/oauth2/authorize?appid=" + APP_ID
           + "&redirect_uri=" + quote(redirect_uri, safe="")
           + "&response_type=code&scope=snsapi_base&state=1400")
    # 不自动跟随，先确认第一步确实给出了 302；200 通常是授权被拒或登录态已失效
    first = session.get(url, timeout=25, allow_redirects=False)
    if first.status_code != 302:
        raise ChaoxingError("SHELF_TOKEN_FAILED",
                            "OAuth 授权失败（HTTP " + str(first.status_code) + "）")

    # 跟到 wfLogin，它会把 token 放在跳转地址的 fragment / query 里而不是响应体
    second = session.get(first.headers["Location"], timeout=25, allow_redirects=False)
    location = second.headers.get("Location", "")
    # token 可能在 ?token= 或 #token= 之后，两种都兼容；遇到 & 或空白即结束
    match = re.search(r"[?&#]token=([^&\s]+)", location)
    if not match:
        raise ChaoxingError("SHELF_TOKEN_FAILED", "wfLogin 未返回 shelf token")
    token = match.group(1)
    # 抠出来的串可能是错误页片段，过一遍 JWT 结构校验再往下用，
    # 否则问题会延后成「成绩接口 401」，排查成本高得多。
    if not verify_shelf_token(token):
        raise ChaoxingError("SHELF_TOKEN_FAILED", "拿到的 shelf token 格式无效")
    return token


# 专供成绩接口的 Session：shelf 域的凭据既要放请求头 token，又要以 Cookie 形式存在，
# 两者少一个都会被判未登录（这是第三个域最容易踩的坑）。
def shelf_session(cookies, shelf_token):
    session = requests.Session()
    session.headers.update({
        "User-Agent": UA,
        "Accept": "application/json, text/plain, */*",
        "Referer": SHELF + "/",
        # 成绩接口真正校验的是这个请求头，Cookie 只是顺带带着
        "token": shelf_token,
    })
    # 把门户 Cookie 也塞进去：部分接口会同时看 hall 域的登录态
    session.cookies.update(cookies)
    # 再单独种一个 shelf 域自己的 token Cookie，域必须显式指定，
    # 否则会被写到默认域上，接口端读不到。
    session.cookies.set("token", shelf_token, domain="shelf.chaoxing.com")
    return session


# 所有成绩类接口的统一出口：拼基址、发 GET、把响应转成 dict。
# 单独抽出来的价值在于「非 JSON 响应」的统一处理——超星掉线时会返回 HTML 登录页，
# 直接 response.json() 抛出的 ValueError 混在业务代码里很难分辨原因。
def call_api(session, path, **params):
    # params 为空时传 None，避免在 URL 上留一个裸 ?，个别网关会因此判非法请求
    response = session.get(SHELF + path, params=params or None, timeout=25)
    try:
        return response.json()
    # 转不成 JSON 说明拿到的是登录页或 502 页面，带上状态码抛业务错，
    # 让上层能判断「是不是 shelf token 过期了」（通常是 401 + HTML）。
    except ValueError:
        raise ChaoxingError("UPSTREAM_BAD_RESPONSE",
                            "成绩接口返回了非 JSON 内容（HTTP "
                            + str(response.status_code) + "）")


# 学期列表是懒加载的入口：前端先拿这一份列表，再按需拉某个学期的成绩，
# 避免一登录就把所有学期的成绩全查一遍。
def fetch_terms(session):
    """返回 (当前学期, 学期列表)。"""
    # 当前学期只在「学校把学期配置成不在列表里」时才需要补，所以缺省给空串
    current = (call_api(session, "/api/resultClassCourse/queryCurrentTerm")
               .get("data") or "")
    # 历史学期列表，data 可能为 null，兜成空数组以免后面 for 报 TypeError
    raw = call_api(session, "/api/resultClassCourse/queryMicTermList").get("data") or []
    # 只要 term 字段有值的条目：接口里混着一些只有名称没有编码的脏数据，
    # 拿这类 term 去查成绩一定返回空。
    terms = [item.get("term") for item in raw if item.get("term")]
    # 当前学期有时压根不在历史列表里（新学期刚开），插到最前面让前端默认选中
    if current and current not in terms:
        terms.insert(0, current)
    return current, terms


# 汇总统计。之所以自己算而不用服务端的数字，见 docstring：avgPoint 实测恒为 0，
# 学分与绩点必须逐个课程累加后算加权平均。
def summarize(courses):
    """按学分加权计算平均绩点。

    服务端 getStudentAvgPoint 返回的 avgPoint 实测恒为 0.00（学校没启用），
    所以绩点必须自己算，否则页面上永远是 0。
    """
    total_credit = 0.0
    # 分子是「绩点 × 学分」的累加，分母是学分合计，两者相除就是加权平均绩点
    numerator = 0.0
    denominator = 0.0
    for row in courses:
        # 学分字段可能是 null、空串或 "2.5" 这种字符串，统一 float 后再累加；
        # 转换失败按 0 处理，宁可少算一门也不能让整个统计崩掉。
        try:
            credit = float(row.get("finalCredit") or 0)
        except (TypeError, ValueError):
            credit = 0.0
        # 绩点同理，异常值按 0 计（等同于挂科或无绩点课程）
        try:
            point = float(row.get("finalGradePoint") or 0)
        except (TypeError, ValueError):
            point = 0.0
        total_credit += credit
        numerator += point * credit
        denominator += credit
    # 返回结构直接给前端用：总学分保留 1 位、绩点保留 2 位，课程数用列表长度
    return {
        "totalCredit": round(total_credit, 1),
        # 分母为 0（一学期没选课或学分全是脏数据）时必须短路返回 0.0，
        # 否则 ZeroDivisionError 会让整个学期查询 500。
        "gpa": round(numerator / denominator, 2) if denominator else 0.0,
        "courseCount": len(courses),
    }


# 单个学期成绩的聚合：发布状态 + 课程明细 + 统计，三块拼成一个字典返回。
# 前端点某个学期时只会命中这里一次，所以三个接口串行发即可，没必要并发。
def fetch_term(session, term):
    """取单个学期的成绩，含发布状态与统计。"""
    # checkReleaseState 决定「成绩已发布」还是「尚未公布」，data 是真值即已发布
    released = bool(call_api(session, "/api/resultStudent/checkReleaseState",
                             term=term).get("data"))
    # 分页参数写死 100 条：一个学期不可能超过这个量，翻页逻辑纯属多余
    rows = call_api(session, "/api/resultStudent/queryList4Student",
                    term=term, currentPage=1, pageSize=100).get("data") or {}
    # data 正常是 {rows: [...], total: n}，但未发布时可能返回 null 或数组，
    # 这里按 dict 兜底，非 dict 就当没有课程。
    courses = rows.get("rows", []) if isinstance(rows, dict) else []
    # releaseState=1 才返回及格/挂科门数；未发布时这个接口给的是空对象，故兜成 {}
    avg = call_api(session, "/api/resultStudent/getStudentAvgPoint",
                   term=term, releaseState=1).get("data") or {}
    summary = summarize(courses)
    # 及格/挂科门数沿用服务端的值（这两个字段是可信的，只有 avgPoint 不可信）
    summary["passCount"] = avg.get("passCount")
    summary["noPassCount"] = avg.get("noPassCount")
    # empty 单独给出，让前端能在「已发布但这学期没课」时显示空状态而不是 0 分卡片
    return {"term": term, "released": released, "courses": courses,
            "summary": summary, "empty": len(courses) == 0}
