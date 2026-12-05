#!/usr/bin/env bash
# 答辩前一键自检：三服务 + 后端接口 + 数据卫生 + 产物新鲜度
# 用法：bash scripts/selfcheck.sh
# 判红：任何一项 ❌ 都要修完再录屏/答辩；退出码非 0 表示有 FAIL
# ---------------------------------------------------------------------------
# 职责：把「能演示」这件事拆成 5 段可自动判定的检查——端口在听、接口按约定返回码、
# 成绩服务与前端活着、库里有没清干净的测试数据、jar/dist 是否比源码新。
# 架构位置：仓库根 scripts/ 下，纯 curl + ss + docker exec，不依赖 mvn/npm，也不改任何状态。
# 设计：所有失败都只置 FAIL=1 继续跑完（bad 不 exit），这样一次输出能看全所有问题；
# 退出码取 FAIL，方便在别的脚本或 CI 里 `bash selfcheck.sh || echo 别演示`。
# 坑：账号密码默认 user/123456 是演示账号，换库后要改；mysql 口令写死 -proot，
# 与 docker-compose.yml 的 MYSQL_ROOT_PASSWORD 默认值一致（改了要同步，否则 [4] 全红）。
set -uo pipefail

# 后端地址：默认本机 8080，可用 BASE 覆盖去验临时实例（例如 8081 起包冒烟）
BASE=${BASE:-http://127.0.0.1:8080}
# 成绩服务地址：默认本机 8000，独立进程，端口与 grade-service/start.sh 一致
GRADE=${GRADE:-http://127.0.0.1:8000}
# 前端 dev server 地址：默认 5173，只检查首页能否返回 200
FRONT=${FRONT:-http://127.0.0.1:5173}
# 自检用的普通用户名；演示库里自带的 user 账号
USER_NAME=${USER_NAME:-user}
# 自检用的密码，与上面账号配套；不要把真实密码提交进这个文件
USER_PASS=${USER_PASS:-123456}
# 仓库根：由脚本路径上跳一级，第 5 段找 jar/dist 都靠它，因此在任意 cwd 下执行都对
ROOT=$(cd "$(dirname "$0")/.." && pwd)
# 全局失败标记：bad() 会把它置 1，最后决定退出码；初值 0 表示还没发现失败
FAIL=0

# 单项通过：只打绿色勾，不动 FAIL
ok() { printf '  ✅ %s\n' "$1"; }
# 单项失败：打红叉并把 FAIL 置 1，但**不退出**，好让后面的检查继续跑完
bad() { printf '  ❌ %s\n' "$1"; FAIL=1; }
# 取接口返回体里的 code 字段（不是 HTTP 状态码），用来判断 RestBean 的业务码
code_of() { # $1=url $2=token
  # ${2:+...} 是「有 token 才展开」的参数扩展，未登录用例传空串时不会带上 Authorization 头；
  # -m 5 防止某个接口挂住把整轮自检拖死
  curl -s -m 5 ${2:+-H "Authorization: Bearer $2"} "$1" |
    # 用 python 解析 JSON 而不是 grep 正则，避免 data 里出现 "code" 字样时误匹配；
    # 2>/dev/null 吞掉非 JSON（比如 500 的 HTML 错误页）导致的解析报错，此时输出为空
    python3 -c 'import sys,json;print(json.load(sys.stdin).get("code"))' 2>/dev/null
}

echo "[1] 端口"
# 三个业务端口：8080 后端、5173 前端 dev server、8000 成绩服务，缺一个演示就走不通
for p in 8080 5173 8000; do
  # ss -ltn 列出所有 TCP 监听端口，grep ":$p " 结尾带空格是为了避免 8080 命中 80800 这种前缀误判；
  # 命中即 ok，未命中即 bad，一行覆盖两个分支
  ss -ltn 2>/dev/null | grep -q ":$p " && ok ":$p 在听" || bad ":$p 没起"
done

echo "[2] 后端接口"
# 先登录换 token：后续所有需要鉴权的用例都复用它；-X POST -d 走表单，与前端 /api/auth/login 一致
T=$(curl -s -m 5 -X POST -d "username=$USER_NAME&password=$USER_PASS" "$BASE/api/auth/login" |
  # 从 {code,data:{token}} 里取 data.token；账号密码错时该字段不存在，get 链回到空串
  python3 -c 'import sys,json;print(json.load(sys.stdin).get("data",{}).get("token",""))' 2>/dev/null)
# 拿到 token 才可能继续做鉴权用例；拿不到就明确提示去查账号密码（也可能后端没起）
[ -n "$T" ] && ok "登录拿到 token（${USER_NAME}）" || bad "登录失败，检查账号密码"

# 只有登录成功才跑这批，否则下面每条都会因为 401 而刷屏
if [ -n "$T" ]; then
  # 正常路径清单：帖子列表/分类、教务通知、图书馆、通知列表、论坛公告，全部应返回 code=200；
  # 地址里的 \& 转义是因为未加引号的 for 列表里 & 会被当成后台执行符；
  # 行尾反斜杠把第二行接进同一个 for 列表，不用数组是为了保持纯 POSIX 写法
  for u in /api/forum/list?page=1\&size=3 /api/forum/types /api/campus/notices?page=1\&size=2 \
           /api/campus/library?page=1\&size=2 /api/notification/list?page=1\&size=2 /api/forum/announcement; do
    # 带 token 请求，取业务码
    c=$(code_of "$BASE$u" "$T")
    # 200 才算通；失败时把实际码打出来，401/403/500 能直接指向是哪类问题
    [ "$c" = "200" ] && ok "$u" || bad "$u → code=$c"
  done
  # 参数非法必须 400（P0-3 回归）
  # 这两条是曾经踩过的坑：id=abc 服务端 500、page=abc 静默返回第一页；现在都要求统一 400
  for u in /api/forum/detail?id=abc /api/forum/list?page=abc; do
    # 同样带 token，否则 401 会掩盖真正的参数校验问题
    c=$(code_of "$BASE$u" "$T")
    # 必须是 400；不是就把实际码打出来，提示「应为 400」
    [ "$c" = "400" ] && ok "坏参数返回 400：$u" || bad "坏参数 code=$c（应为 400）：$u"
  done
  # 未带 token 必须 401
  # 故意不传第二个参数，code_of 里就不会带 Authorization 头
  c=$(code_of "$BASE/api/forum/list?page=1")
  # 401 说明 JWT 过滤器还在生效；返回 200 往往意味着放行了公开路径，是严重回归
  [ "$c" = "401" ] && ok "未登录访问被拦（401）" || bad "未登录访问 code=$c（应为 401）"
fi

echo "[3] 成绩服务与前端"
# health 里的 "ok":true 是成绩服务唯一的存活标志；正则里留一个空格兼容 json.dumps 的默认分隔符
curl -s -m 5 "$GRADE/grade/api/health" | grep -q '"ok": *true' && ok "grade health" || bad "grade health"
# 只看 HTTP 状态码（-o /dev/null 丢正文），dev server 起来后首页必然是 200
c=$(curl -s -m 5 -o /dev/null -w '%{http_code}' "$FRONT/")
# 非 200 常见原因：vite 还没编译完、端口被别的进程占着、5173 被 HTTPS 站点顶替
[ "$c" = "200" ] && ok "前端首页 200" || bad "前端首页 $c"

echo "[4] 数据卫生"
# 没有 docker 就整段跳过：这部分只能靠容器里的 mysql 客户端查库（本机没装 mysql CLI）
if command -v docker >/dev/null 2>&1; then
  # 查询包装函数：-N 去掉列名只输出值，2>/dev/null 把「容器不存在」之类的噪声吞掉，交给调用方判空；
  # 口令写死 root 与 docker-compose.yml 的默认值一致，改成 .env 里的真实口令才能连上
  q() { docker exec mysql8 mysql -uroot -proot -N -e "use test; $1" 2>/dev/null; }
  # 先确认库能连上并拿到帖子总数：这个数也是答辩时的口径（AGENTS.md 记录的演示基线）
  n=$(q 'select count(*) from db_topic;')
  # 能取到数说明容器在跑、库 test 存在；取不到就是容器名不对或没起
  [ -n "${n:-}" ] && ok "帖子总数 $n" || bad "连不上 MySQL 容器 mysql8"
  # 遗留测试帖黑名单：这些标题是调试期反复发出来的垃圾数据，出现在首屏会很难看；
  # 用 title in (...) 精确匹配而不是 like，避免误伤正常帖
  junk=$(q "select count(*) from db_topic where title in ('测试帖子','测试我是测试帖子','dasd','da da','sdaddsad','阿松大','捡来哦');")
  # ${junk:-1}：查询失败（变量为空）时按 1 处理，避免空串 == 0 造成的假通过
  [ "${junk:-1}" = "0" ] && ok "首屏无遗留测试帖" || bad "还有 $junk 条测试帖，建议清理"
  # 孤儿点赞：left join 后 t.id is null 说明 tid 指向的帖子已被删，这类行列表页永远看不到却占计数
  orph_l=$(q 'select count(*) from db_topic_interact_like l left join db_topic t on t.id=l.tid where t.id is null;')
  # 孤儿收藏：同上，收藏列表里会出现「点进去 400 帖子不存在」的空卡片
  orph_c=$(q 'select count(*) from db_topic_interact_collect c left join db_topic t on t.id=c.tid where t.id is null;')
  # 两者都为 0 才算干净；条件写在同一行并用 || 换行续写提示，两个计数一起报更有诊断价值
  [ "${orph_l:-1}" = "0" ] && [ "${orph_c:-1}" = "0" ] && ok "无孤儿点赞/收藏" ||
    # 失败提示里用 ${var:-?}，查询失败时显示 ? 而不是空，能区分「0 条」和「没查出来」
    bad "孤儿数据：点赞 ${orph_l:-?} 条、收藏 ${orph_c:-?} 条"
else
  # 没装 docker 不算环境问题（本机基础设施是容器跑的，正常都有），但这里仍按失败报，避免漏检
  bad "没有 docker 命令，跳过数据库检查"
fi

echo "[5] 产物新鲜度"
# 取 target 下最新的 jar：-printf '%T@ %p' 输出「时间戳 路径」，按时间数值倒序取第一行再切掉时间戳；
# 用 find 而不是 ls 是为了不解析 ls 的列格式（文件名含空格时会错位）
JAR=$(find "$ROOT/my-project-backen/target" -maxdepth 1 -name '*.jar' -printf '%T@ %p\n' 2>/dev/null |
  sort -rn | head -1 | cut -d' ' -f2-)
# 有 jar 才谈得上「新不新」
if [ -n "$JAR" ]; then
  # 找任何一个比 jar 新的 .java 源文件：-print -quit 找到第一个就停，省得扫全树
  newer=$(find "$ROOT/my-project-backen/src" -name '*.java' -newer "$JAR" -print -quit 2>/dev/null)
  # 没有更新文件说明 jar 覆盖了全部源码改动；否则跑的是旧包（旧包可能烤着失效凭据，
  # 详见 AGENTS.md 第 8 节第 7 条），必须重新打包
  [ -z "$newer" ] && ok "jar 比源码新（$(basename "$JAR")）" || bad "源码比 jar 新（$newer），重新 mvn -DskipTests package"
else
  # 连 jar 都没有：要么没打包，要么 target 被 clean 掉了
  bad "target 下没有 jar，先 mvn -DskipTests package"
fi
# 前端产物只查 dist/index.html 是否存在：npm run build 能出的最小证明，不校验 chunk 体积
[ -e "$ROOT/my-project-fronted/dist/index.html" ] && ok "前端 dist 已构建" || bad "前端没构建（npm run build）"

# 空行把统计结果与上面的检查项隔开，终端里更好读
echo
# 收尾总结：FAIL=0 才允许演示；两种文案都带明确下一步
[ "$FAIL" = "0" ] && echo "全部通过，可以演示。" || echo "有失败项，修完再来。"
# 退出码即结论：0 全绿，1 有失败项（给外部脚本或人工判红用）
exit "$FAIL"
