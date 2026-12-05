#!/usr/bin/env bash
# 演示环境一键管理：启动 / 停止 / 状态 / 数据库快照 / 恢复 / 打开浏览器
#
#   bash scripts/demo-env.sh start      # 起后端 8080、前端 5173、成绩 8000
#   bash scripts/demo-env.sh status     # 端口 + 健康检查 + 演示数据条数
#   bash scripts/demo-env.sh stop       # 停掉本脚本启动的进程
#   bash scripts/demo-env.sh restart
#   bash scripts/demo-env.sh snapshot   # 备份当前数据库到 /data/demo-video/backup
#   bash scripts/demo-env.sh restore    # 恢复最近一次备份（或指定文件）
#   bash scripts/demo-env.sh open       # 用独立 Chrome 配置打开前端
#
# 说明：
# - 基础设施（MySQL/Redis/RabbitMQ/MinIO）由 Docker 提供，本脚本不启停它们。
# - 日志和 PID 在 ~/.cache/demo-video/run，录像出问题先看这里的 *.log。
# - 前端必须用 dev server：生产 dist 没有 /grade 代理和 /images 反代。
# ---------------------------------------------------------------------------
# 职责：把「论坛后端 8080 + 前端 dev server 5173 + FastAPI 成绩服务 8000」三条进程
# 按依赖顺序拉起/优雅停掉，并额外提供录屏要用的数据库快照恢复与独立浏览器配置打开。
# 架构位置：仓库根 scripts/ 下的运维脚本，只在演示/答辩时用，不参与 Java 与 Vue 的编译产物。
# 设计：只管三个应用进程，Docker 里的 MySQL/Redis/RabbitMQ/MinIO 一律不碰（平时已在跑，
# 重复起会端口冲突）；每个服务用 setsid + nohup 脱离终端，pid 与日志统一丢进 $RUN_DIR。
# 坑（本段为什么在 set 之后）：脚本自身第 225 行用 sed -n '2,16p' 打印用法，
# 第 2~16 行正好是上面的头部注释；任何插在它前面的新行都会把 usage 内容挤掉，所以说明只能跟在第 16 行后面。
# 坑：只有 -uo pipefail 没有 -e，是故意的 —— 三个服务各自失败互不牵连，失败用 die 显式退出。
set -uo pipefail

# 仓库根：由脚本自身路径（BASH_SOURCE[0]）上跳一级得到，因此在任何 cwd 下执行都能定位各子项目
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# 本地敏感配置（MAIL_* / WEATHER_API_KEY）放在根目录 .env，已在 .gitignore 中
# 文件存在才 source：新克隆的仓库没有 .env，缺它就跳过而不是报错
if [[ -f "$ROOT/.env" ]]; then
    # set -a 让后续 source 进来的变量自动 export，后端子进程才能继承到这些凭据
    set -a
    # shellcheck disable=SC1090
    # 加载 .env；不用 source 的产物做判断，是为了兼容手写的空格/引号写法
    source "$ROOT/.env"
    # 关掉自动 export，避免脚本自己后续临时变量也污染环境
    set +a
fi
# 运行时目录：pid 与 *.log 都放这里，缺省在 ~/.cache 下，可用 DEMO_RUN_DIR 改到别处
RUN_DIR="${DEMO_RUN_DIR:-$HOME/.cache/demo-video/run}"
# 数据库备份目录：默认放 /data（根分区小），/data 不可写时用 DEMO_BACKUP_DIR 覆盖到别处
BACKUP_DIR="${DEMO_BACKUP_DIR:-/data/demo-video/backup}"
# Java 路径必须写死：系统没有装 java，只有 GraalVM 17 这一份，可用 DEMO_JAVA 覆盖
JAVA="${DEMO_JAVA:-$HOME/.jdks/graalvm-jdk-17.0.12/bin/java}"
# Node 同理走 nvm 里的绝对路径，避免依赖交互式 shell 的 PATH
NODE="${DEMO_NODE:-$HOME/.nvm/versions/node/v22.23.3/bin/node}"
# MySQL root 密码：优先取 .env 里的 MYSQL_ROOT_PASSWORD，与 docker-compose.yml 的默认值保持一致
DB_PASS="${MYSQL_ROOT_PASSWORD:-root}"
# Chrome 独立用户目录：避免污染日常浏览器配置，录屏时的布局/缩放不会丢
CHROME_PROFILE="${DEMO_CHROME_PROFILE:-$HOME/.cache/demo-chrome}"

# 先建运行时目录；建不出来说明 HOME 不可写，后面所有 pid/日志都无从落盘，直接退出
mkdir -p "$RUN_DIR" 2>/dev/null || { echo "无法创建 $RUN_DIR" >&2; exit 1; }
# pid 文件目录就等同于运行时目录，单独取个别名只为下面读起来清楚
PID_DIR="$RUN_DIR"

# 普通进度输出（青色前缀，便于在终端里与警告/错误区分）
say()  { printf '\033[1;36m[demo]\033[0m %s\n' "$*"; }
# 警告输出（黄色）：用于「没就绪」「端口仍被占」这类不中断流程的情况
warn() { printf '\033[1;33m[demo]\033[0m %s\n' "$*"; }
# 致命错误（红色，写 stderr 后退出 1）：参数非法、缺 jar、缺解释器时使用
die()  { printf '\033[1;31m[demo]\033[0m %s\n' "$*" >&2; exit 1; }

# 纯 bash 探测端口是否被监听：借用 /dev/tcp 建一次连接，不额外依赖 nc/lsof
port_open() { (exec 3<>"/dev/tcp/127.0.0.1/$1") >/dev/null 2>&1; }

# 取 URL 的 HTTP 状态码，用于健康检查
http_code() {
    # 存放状态码的局部变量，避免污染全局
    local c
    # -m 3 限 3 秒，防止后端卡死时整个脚本被拖住；-o /dev/null 丢掉响应体只看码
    c="$(curl -s -o /dev/null -m 3 -w '%{http_code}' "$1" 2>/dev/null)"
    # curl 失败时可能输出空串，统一成 000，后面比较时语义更明确
    [[ -n "$c" ]] || c=000
    # 只输出三位状态码，调用方直接命令替换即可
    printf '%s' "$c"
}

# 监听该端口的进程 pid（pid 文件丢了 / setsid 中转时兜底）
# ss 的 -p 需要权限才能看到别人的进程，拿不到就返回空，调用方必须判空
port_pid() {
    # -H 去掉表头，-ltnp 只看 TCP 监听并带进程信息；grep 取第一个 pid= 字段后切出数字
    ss -H -ltnp "sport = :$1" 2>/dev/null | grep -o 'pid=[0-9]*' | head -1 | cut -d= -f2
}

# 服务就绪后，把真正的监听进程 pid 写回 pid 文件
# setsid 会让 nohup 记录的 $! 与实际监听进程不一致（多一层中转），所以必须按端口反查一次
resolve_pid() { # 名称, 端口；只处理本次脚本启动的服务
    # 没有 .started 标记说明这个服务本次没被脚本启动（可能是手工起的），不能覆盖别人的 pid 文件
    [[ -f "$PID_DIR/$1.started" ]] || return 0
    # 端口上真正的监听进程
    local p
    # 反查端口；查不到（权限不足或刚退出）就保持原 pid 文件不动
    p="$(port_pid "$2")"
    # 查到才写回，写入的是监听进程而不是 setsid 外壳
    [[ -n "$p" ]] && echo "$p" >"$PID_DIR/$1.pid"
}

# 轮询等待 HTTP 就绪：Spring Boot 冷启动常常 20 秒以上，用固定 sleep 猜时间不可靠
wait_http() { # url, 期望码, 超时秒, 名称
    # 全部用局部变量，避免多次调用之间互相干扰；i 是已等待秒数
    local url="$1" want="$2" timeout="${3:-90}" name="$4" i=0 code
    # 每秒探一次，最多 timeout 秒；不用 curl --retry 是为了能自己控制日志节奏
    while (( i < timeout )); do
        # 取当前状态码
        code="$(http_code "$url")"
        # 命中期望码就立刻返回成功，不浪费剩余等待时间
        [[ "$code" == "$want" ]] && { say "$name 就绪（HTTP $code）"; return 0; }
        # 没就绪：等 1 秒并累计计时，等价于 sleep 后重试
        sleep 1; (( i++ ))
    done
    # 超时：给出最后一次状态码和日志目录，提示排查方向而不是直接崩掉
    warn "$name 未在 ${timeout}s 内就绪（最后一次 HTTP $code），看 $PID_DIR/*.log"
    # 返回非 0，让调用方决定是否视为致命（本脚本统一 || true，允许部分服务没起来）
    return 1
}

# 启动后端：Spring Boot fat jar，端口 8080
start_backend() {
    # 幂等：8080 已经有人监听（可能是 IDEA 里跑的）就直接跳过，不重复起一个抢端口的进程
    port_open 8080 && { say "后端 8080 已在运行，跳过"; return 0; }
    # 解释器不存在就没法继续，这是硬依赖（系统无 java，必须走 GraalVM 绝对路径）
    [[ -x "$JAVA" ]] || die "找不到 Java：$JAVA"
    # 待启动的 jar 路径
    local jar
    # 按修改时间倒序取第一个：target 下可能残留多个历史版本，永远跑最新的那个
    jar="$(ls -t "$ROOT"/my-project-backen/target/*.jar 2>/dev/null | head -1)"
    # 没有产物就明确让用户先打包，避免报一个含糊的「jar 不存在」
    [[ -n "$jar" ]] || die "没有构建产物，先跑：cd my-project-backen && mvn -DskipTests package"
    # 打印 jar 文件名，便于确认跑的是不是刚打出来的包（旧包可能烤着已失效的凭据）
    say "启动后端：$(basename "$jar")"
    # 子 shell 内先 cd 到后端目录（application.yml 的相对路径配置依赖 cwd），
    # setsid 脱离终端会话防止关终端时被 SIGHUP 带走，nohup 再兜一层，输出重定向到日志；
    # 后台启动后立刻把外壳 pid 写文件，稍后由 resolve_pid 用端口反查纠正成真实监听 pid
    ( cd "$ROOT/my-project-backen" && setsid nohup "$JAVA" -jar "$jar" >"$PID_DIR/backend.log" 2>&1 & echo $! >"$PID_DIR/backend.pid" )
    # 打上「本次由脚本启动」的标记，stop 与 resolve_pid 都以它为前提
    : >"$PID_DIR/backend.started"
}

# 启动前端：必须是 Vite dev server，因为 /grade 代理与 /images 反代只存在于 dev server
start_frontend() {
    # 5173 已在监听说明 dev server 活着，直接复用（热更新也在跑，重复起会端口自增到 5174）
    port_open 5173 && { say "前端 5173 已在运行，跳过"; return 0; }
    # 没有 node 可执行文件就无法跑 vite，给出绝对路径方便核对 nvm 是否装好
    [[ -x "$NODE" ]] || die "找不到 Node：$NODE"
    # 提示用户现在起的是 dev server 而非静态产物，避免误以为在验证 dist
    say "启动前端 dev server"
    # 与后端同套路：cd 到前端目录（vite 按 cwd 找 vite.config.js 与 node_modules），
    # 直接执行 node_modules 里的 vite.js 而不走 npm，省掉 npm 外壳进程、pid 更干净；
    # 绑 127.0.0.1 只监听本机，演示环境不需要局域网访问，也更安全
    ( cd "$ROOT/my-project-fronted" && setsid nohup "$NODE" node_modules/vite/bin/vite.js \
        --host 127.0.0.1 --port 5173 >"$PID_DIR/frontend.log" 2>&1 & echo $! >"$PID_DIR/frontend.pid" )
    # 记录启动标记
    : >"$PID_DIR/frontend.started"
}

# 启动成绩服务：FastAPI + uvicorn，端口 8000，入口交给 grade-service/start.sh（内部用自带 .venv）
start_grade() {
    # 8000 已监听就跳过，避免 uvicorn 因端口占用直接退出却留下误导性 pid
    port_open 8000 && { say "成绩服务 8000 已在运行，跳过"; return 0; }
    # start.sh 必须是可执行的，否则 ./start.sh 会报 Permission denied，提前拦下
    [[ -x "$ROOT/grade-service/start.sh" ]] || die "找不到 grade-service/start.sh"
    # 说明启动方式，成绩服务与论坛后端是两个独立进程，出问题要分开看日志
    say "启动成绩服务（FastAPI）"
    # 沿用同一套脱离终端 + 写 pid 的方式；注意这里执行的是 shell 脚本，由它自己去激活 .venv
    ( cd "$ROOT/grade-service" && setsid nohup ./start.sh >"$PID_DIR/grade.log" 2>&1 & echo $! >"$PID_DIR/grade.pid" )
    # 记录启动标记
    : >"$PID_DIR/grade.started"
}

# 停单个服务：先按 pid 文件优雅终止，失败再按端口找真实监听进程兜底
stop_one() { # 名称, 端口
    # name 用于拼日志/标记文件名，port 用于兜底定位，pid 从 pid 文件读出，killed 记录实际杀掉的是谁
    local name="$1" port="$2" pidfile="$PID_DIR/$1.pid" pid="" killed=""
    # 读 pid 文件；文件不存在或内容为空时保持空串，后面统一按「没 pid」处理
    [[ -f "$pidfile" ]] && pid="$(cat "$pidfile" 2>/dev/null)"

    # kill -0 只探测进程是否还活着（不发信号），避免对已退出的 pid 报 No such process
    if [[ -n "$pid" ]] && kill -0 "$pid" 2>/dev/null; then
        # 先发 TERM：让 Spring/uvicorn 有机会跑完关停钩子（连接池、Redis 客户端优雅关闭）
        kill -TERM "$pid" 2>/dev/null
        # 记下真正被终止的 pid，最后好回显给用户
        killed="$pid"
        # 最多等 15 秒让进程自己退，退出即 break，不用白等满
        for _ in $(seq 1 15); do kill -0 "$pid" 2>/dev/null || break; sleep 1; done
        # 还在就 KILL 强杀：此时可能是线程卡死或 JMX 端口未释放，只能硬停
        kill -0 "$pid" 2>/dev/null && kill -KILL "$pid" 2>/dev/null
    fi
    # 无论杀没杀，都要清掉 pid 与启动标记，否则下次 start 的幂等判断会读到过期状态
    rm -f "$pidfile" "$PID_DIR/$name.started"

    # 端口还在：setsid 中转或 pid 文件过期，按端口找真正监听的进程
    if port_open "$port"; then
        # 等 1 秒让内核回收端口，刚 KILL 完立刻查 ss 常常还能看到 TIME_WAIT 的残留项
        sleep 1
        # 反查真正监听该端口的 pid
        pid="$(port_pid "$port")"
        # 查到了才继续，查不到（权限不足）就留到下面的告警里提示用户手工确认
        if [[ -n "$pid" ]]; then
            # 把进程命令行截断到 90 字符一起打出来，防误杀时用户能一眼判断是不是本项目的进程
            warn "$name 仍占用 $port，按端口找到 pid $pid：$(ps -p "$pid" -o cmd= | cut -c1-90)"
            # 同样先 TERM 后 KILL，步骤与上面按 pid 杀时一致
            kill -TERM "$pid" 2>/dev/null
            # 记录被杀 pid
            killed="$pid"
            # 兜底场景只等 10 秒（进程多半是异常状态，等太久没意义）
            for _ in $(seq 1 10); do kill -0 "$pid" 2>/dev/null || break; sleep 1; done
            # 仍未退出就强杀
            kill -0 "$pid" 2>/dev/null && kill -KILL "$pid" 2>/dev/null
        fi
    fi

    # 收尾汇报：端口仍被监听时明确提醒「可能不是本项目进程」，避免用户以为脚本失败
    if port_open "$port"; then
        warn "$name 端口 $port 仍在监听，请手动确认（可能不是本项目的进程）"
    # 端口已释放且确实杀过进程，才算「已停止」
    elif [[ -n "$killed" ]]; then
        say "已停止 $name（pid $killed）"
    else
        # 既没杀到进程端口也没人听，说明本来就没跑，这是正常情况不是错误
        say "$name 未运行"
    fi
}

# start 子命令：先清标记 -> 依次起三个服务 -> 逐个等就绪 -> 纠正 pid
cmd_start() {
    # 清掉上次遗留的 .started：标记只代表「本次运行」，不清理会导致 stop 误判、resolve_pid 乱写 pid
    rm -f "$PID_DIR"/*.started
    # 顺序固定：后端（依赖 MySQL/Redis/RabbitMQ）→ 前端（只是静态外壳）→ 成绩服务（与论坛无关）
    start_backend; start_frontend; start_grade
    # 用 /api/forum/types 探后端：它在公开路径之外且会返回 401，能证明 Spring 容器已起来并装了过滤器链
    wait_http "http://127.0.0.1:8080/api/forum/types" 200 90 "后端" || true
    # 前端 40 秒足够 vite 冷启动；首页返回 200 即说明 index.html 与插件链正常
    wait_http "http://127.0.0.1:5173/" 200 40 "前端" || true
    # 成绩服务依赖 ddddocr/onnxruntime 加载，给 40 秒；health 是它唯一不校验会话的接口
    wait_http "http://127.0.0.1:8000/grade/api/health" 200 40 "成绩服务" || true
    # 三项都等完后按端口反查真实监听 pid，覆盖掉 setsid 外壳的 pid
    resolve_pid backend 8080
    # 同上，前端
    resolve_pid frontend 5173
    # 同上，成绩服务
    resolve_pid grade 8000
    # 把三个入口地址一次性打出来，省得答辩时翻文档找路由
    say "前端：http://127.0.0.1:5173/    管理端：/admin    成绩：/index/grade"
    # 日志目录：服务起来了但接口报错时第一现场，必须回显
    say "日志目录：$PID_DIR"
}

# stop 子命令：与启动顺序相反，先停成绩服务再前端最后后端
cmd_stop() {
    # 成绩服务独立进程，先停它不影响论坛演示
    stop_one grade 8000
    # 前端 dev server 无状态，停掉最安全
    stop_one frontend 5173
    # 后端最后停：它会刷新 Redis 黑名单/缓存，留到最后可以少一次冷启动
    stop_one backend 8080
}

# status 子命令：只读检查，不改任何状态，给答辩前做体检用
cmd_status() {
    # 复用的状态码变量
    local code
    # 分区标题，让输出在终端里分段可读
    printf '\n== 三个服务 ==\n'
    # 每项是「名称 端口 URL」，用空格分隔以便 set -- 拆成 $1/$2/$3；行尾反斜杠把三个字符串接成一个命令
    for pair in "后端 8080 http://127.0.0.1:8080/api/forum/types" \
                "前端 5173 http://127.0.0.1:5173/" \
                "成绩 8000 http://127.0.0.1:8000/grade/api/health"; do
        # 用 set -- 把当前这一项拆成位置参数，避免再起一次 read/awk 子进程
        set -- $pair
        # 取状态码（连不上会是 000，一眼能看出没起）
        code="$(http_code "$3")"
        # %-6s / %-5s 左对齐补空格，让三行状态码竖直对齐
        printf '  %-6s :%-5s HTTP %s\n' "$1" "$2" "$code"
    done
    # 基础设施分区标题
    printf '\n== 基础设施 ==\n'
    # 用 docker ps 的格式化输出只保留名字与状态，再按本项目的四个容器名过滤；
    # docker 不可用时 grep 无输入，走 || warn 分支提示
    docker ps --format '  {{.Names}}\t{{.Status}}' 2>/dev/null | grep -E 'mysql8|redis_5.0|rabbitmq|minio' || warn "docker 不可用？"
    # 演示数据分区标题
    printf '\n== 演示数据 ==\n'
    # 只有 3306 通才查库，否则 docker exec 会连不上并刷一堆错误
    if port_open 3306; then
        # -N 去掉列名只留值；union all 把七张表的 count 拼成一组纵向输出，少起七次连接
        # 这七个数是答辩演示前的数据基线：某一类突然变 0，说明表被清空或增量脚本 p5 没执行
        docker exec mysql8 mysql -uroot -p"$DB_PASS" --default-character-set=utf8mb4 -N -e "
            select concat('  账号 ', count(*)) from test.db_account
            union all select concat('  帖子 ', count(*)) from test.db_topic
            union all select concat('  评论 ', count(*)) from test.db_topic_comment
            union all select concat('  分类 ', count(*)) from test.db_topic_type
            union all select concat('  未读通知 ', count(*)) from test.db_notification where is_read=0
            union all select concat('  课程 ', count(*)) from test.db_course
            union all select concat('  图书馆 ', count(*)) from test.db_library_resource;" 2>/dev/null    # 任意一张表不存在（比如 p5 没执行）都会让整条查询失败，这里只吞报错、不中断后续检查
    else
        # 3306 不通：MySQL 容器没起或被别的端口占用，后续所有数据检查都会失败，先提示
        warn "MySQL 3306 不通"
    fi
    # 磁盘分区标题：/data 满会让快照与 MinIO 上传失败，答辩前必须看一眼
    printf '\n== 磁盘 ==\n'
    # df 看两个分区就行，用 sed 统一缩进两格与上面的输出对齐
    df -h / /data | sed 's/^/  /'
}

# snapshot 子命令：把 test 库整库导出到带时间戳的文件，并只保留最近 5 份
cmd_snapshot() {
    # 目录建不出来通常意味着 /data 掉了或只读，提示改用 HOME 下的备用目录
    mkdir -p "$BACKUP_DIR" 2>/dev/null || die "无法创建 $BACKUP_DIR（/data 不可写？改成 DEMO_BACKUP_DIR=~/demo-backup）"
    # 文件名带秒级时间戳，排序即时间序，restore 取最后一个就是最新那份
    local file="$BACKUP_DIR/test-$(date +%Y%m%d-%H%M%S).sql"
    # 回显目标路径，方便用户直接拿去恢复或拷走
    say "备份数据库到 $file"
    # --single-transaction 用一致性快照导出，导出期间不锁表（InnoDB 有效）；
    # --routines/--triggers 一并导出存储过程与触发器；导出失败直接 die，不留下半个文件当备份
    docker exec mysql8 mysqldump -uroot -p"$DB_PASS" --single-transaction --routines --triggers \
        --default-character-set=utf8mb4 test >"$file" || die "备份失败"
    # 打印文件大小，能立刻看出导出的不是空库
    ls -lh "$file" | sed 's/^/  /'
    # 轮转：按名字排序后除最后 5 份全删，head -n -5 在不足 5 份时输出为空，xargs -r 保证不执行空 rm
    find "$BACKUP_DIR" -name 'test-*.sql' -type f | sort | head -n -5 | xargs -r rm -f
}

# restore 子命令：用备份覆盖当前 test 库（破坏性操作，故意留 5 秒让人 Ctrl+C）
cmd_restore() { # 可选：备份文件路径
    # 第二个位置参数才是文件路径（$0 是脚本名，$1 是子命令 restore 本身）
    local file="${2:-}"
    # 没指定文件就自动挑最新的那份
    if [[ -z "$file" ]]; then
        # sort 后 tail -1 = 时间戳最新，即最近一次 snapshot 的产物
        file="$(find "$BACKUP_DIR" -name 'test-*.sql' -type f 2>/dev/null | sort | tail -1)"
    fi
    # 文件不存在（含前面 find 结果为空）就中止，绝不对空路径执行重定向
    [[ -n "$file" && -f "$file" ]] || die "找不到备份文件"
    # 明确告知这是覆盖操作并留出反悔时间，避免误按
    warn "即将用 $file 覆盖当前 test 库，Ctrl+C 取消；5 秒后继续"
    # 反悔窗口
    sleep 5
    # -i 保留 stdin，把备份文件灌进 mysql 客户端；成功后提示无需重启后端，
    # 因为列表缓存最多 2 分钟（topic:preview: 的 TTL）会自然过期
    docker exec -i mysql8 mysql -uroot -p"$DB_PASS" --default-character-set=utf8mb4 test <"$file" \
        && say "恢复完成（后端无需重启；列表缓存最多 2 分钟后自然过期）"
}

# open 子命令：用独立 Chrome 配置打开前端，保证录屏时窗口状态干净可复现
cmd_open() {
    # 前端没起就没有可打开的页面，先拦住并提示正确顺序
    port_open 5173 || die "前端没起，先 demo-env.sh start"
    # 回显 profile 目录：换掉它等于换一套浏览器状态（扩展、缩放、登录态都会丢）
    say "独立 Chrome 配置：$CHROME_PROFILE"
    # --user-data-dir 指向独立目录；--no-first-run/--no-default-browser-check 跳过首启弹窗，
    # --disable-features=Translate 关掉翻译气泡（演示界面出现翻译条很难看），
    # --start-maximized 直接最大化，最后重定向掉 Chrome 自身日志并放到后台
    google-chrome \
        --user-data-dir="$CHROME_PROFILE" \
        --no-first-run --no-default-browser-check \
        --disable-features=Translate \
        --start-maximized \
        "http://127.0.0.1:5173/" >/dev/null 2>&1 &
    # 给出全屏与缩放建议：投影/录屏时 125%~150% 字号更清楚
    say "已打开；建议 F11 全屏，页面缩放 125%–150%"
}

# 子命令分发：都不匹配时打印用法并退出 1，避免静默无操作让人以为跑成功了
case "${1:-}" in
    # 起三个服务并等待就绪
    start)    cmd_start ;;
    # 停三个服务
    stop)     cmd_stop ;;
    # 重启：先停、等 2 秒让端口释放，再起，避免 TIME_WAIT 导致的端口占用
    restart)  cmd_stop; sleep 2; cmd_start ;;
    # 只读状态检查
    status)   cmd_status ;;
    # 数据库快照
    snapshot) cmd_snapshot ;;
    # 数据库恢复，透传第二个参数（可指定文件）
    restore)  cmd_restore "$@" ;;
    # 打开独立 Chrome
    open)     cmd_open ;;
    # 默认分支：打印自身第 2~16 行的头部注释当用法（这也是不能在上面插行的原因），然后以 1 退出
    *) sed -n '2,16p' "$0"; exit 1 ;;
esac
