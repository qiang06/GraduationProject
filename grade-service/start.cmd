@echo off
REM 成绩查询服务（FastAPI）在 Windows 演示机上的启动入口：只监听 127.0.0.1:8000，
REM 和论坛后端 :8080、前端 :5173 互不干扰。前端通过 Vite 的 /grade 代理访问它，
REM 所以浏览器侧是同源请求，服务本身不需要开 CORS。
REM Linux 上用同目录的 start.sh，两者参数完全一致，便于答辩时在两个环境间切换。
REM Start the grade query FastAPI service on 127.0.0.1:8000.
REM Uses the py2 virtualenv interpreter on purpose: ddddocr / onnxruntime / opencv live there.
REM
REM To skip the slider captcha on later starts, enable credential persistence first:
REM     set GRADE_PERSIST_CREDENTIAL=1
REM then run this script again.
REM 解释器路径写死成 py2 工作区的虚拟环境：ddddocr / onnxruntime / opencv 只装在那里，
REM 换系统 python 会在导入 ddddocr 时直接失败（滑块识别是登录链路的硬依赖）。
set PY=C:\Users\qiang\Desktop\1\py2\.venv\Scripts\python.exe
REM 换机器或挪动过目录时上面的绝对路径可能不存在；这里退化成 PATH 里的 python，
REM 保证脚本至少能启动（/grade/api/health 会如实显示 ddddocr:false，能看出是解释器不对）。
if not exist "%PY%" set PY=python
REM --app-dir "%~dp0" 把工作目录钉在脚本所在目录，这样在任意路径双击都能找到 app.py；
REM host 固定 127.0.0.1 是边界要求——该服务不校验论坛身份，绝不能暴露到公网。
"%PY%" -m uvicorn app:app --host 127.0.0.1 --port 8000 --app-dir "%~dp0"
