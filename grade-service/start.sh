#!/usr/bin/env bash
# 启动成绩查询服务（FastAPI），监听 127.0.0.1:8000。
# 前端 Vite 通过 /grade 代理到这里，同源、无 CORS。
#
# 依赖装在项目内的 .venv（不进 git）。首次准备：
#     python3 -m venv --without-pip .venv
#     curl -sSL https://bootstrap.pypa.io/get-pip.py -o /tmp/get-pip.py
#     .venv/bin/python /tmp/get-pip.py -i https://pypi.tuna.tsinghua.edu.cn/simple
#     .venv/bin/pip install fastapi uvicorn requests ddddocr
#
# 想跳过滑块验证码（复用 .credentials/ 里的超星凭据）：
#     GRADE_PERSIST_CREDENTIAL=1 ./start.sh
# -e：任何一步失败立刻退出，避免「.venv 坏了还继续往下 echo 一堆提示」；
# -u：引用未定义变量直接报错，防止把空路径传给 python；
# -o pipefail：管道中任一环失败即失败，否则 curl|python 之类的写法会吞掉错误。
set -euo pipefail
# 先切到脚本所在目录：下面用的是相对路径 .venv 和 --app-dir .，
# 从别的目录（比如仓库根）执行时也能找到 app.py 和虚拟环境。
cd "$(dirname "$0")"

# 解释器固定用项目内虚拟环境，不读 PATH：ddddocr / onnxruntime 只装在这里，
# 用系统 python3 会在导入 ddddocr 时失败（滑块识别是登录链路的硬依赖）。
PY=".venv/bin/python"
# 先探测解释器是否可执行，尽早失败并给出可照做的修复步骤，
# 而不是等 uvicorn 报出一句看不懂的 "No module named uvicorn"。
if [ ! -x "$PY" ]; then
    # 错误提示统一走 stderr，避免被调用方重定向 stdout 时冲掉正常输出
    echo "错误：找不到 $PY" >&2
    echo "请先按本文件顶部的说明创建虚拟环境并安装依赖。" >&2
    # 非 0 退出码让上层脚本（或 `&&` 串起来的命令）知道启动失败
    exit 1
fi

# 先打印健康检查地址：服务是常驻前台进程，启动后终端不再回显，
# 这一行是使用者唯一的「接下来该访问哪里」的提示。
echo "成绩查询服务 → http://127.0.0.1:8000/grade/api/health"
# 凭据持久化开关由环境变量控制，默认 0（关闭）：默认把学号密码只留在内存，
# 只有显式设成非 0 时才落盘到 .credentials/，用于跳过滑块、加快演示时的重新登录。
if [ "${GRADE_PERSIST_CREDENTIAL:-0}" != "0" ]; then
    echo "凭据持久化：已开启（可跳过滑块）"
else
    echo "凭据持久化：关闭（登录超星需要过滑块）"
    # 把开启方式直接印出来，省去使用者回头翻文件顶部注释
    echo "  用 GRADE_PERSIST_CREDENTIAL=1 ./start.sh 开启"
fi

# exec 让 uvicorn 顶替当前 shell 成为 1 号进程：Ctrl+C 的信号直达服务本身，
# 不会留一个空转的 bash 父进程；host 固定 127.0.0.1 是边界要求，
# 该服务不校验论坛身份，绝不能监听 0.0.0.0 暴露到公网。
exec "$PY" -m uvicorn app:app --host 127.0.0.1 --port 8000 --app-dir .
