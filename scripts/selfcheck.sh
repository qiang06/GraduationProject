#!/usr/bin/env bash
# 答辩前一键自检：三服务 + 后端接口 + 数据卫生 + 产物新鲜度
# 用法：bash scripts/selfcheck.sh
# 判红：任何一项 ❌ 都要修完再录屏/答辩；退出码非 0 表示有 FAIL
set -uo pipefail

BASE=${BASE:-http://127.0.0.1:8080}
GRADE=${GRADE:-http://127.0.0.1:8000}
FRONT=${FRONT:-http://127.0.0.1:5173}
USER_NAME=${USER_NAME:-user}
USER_PASS=${USER_PASS:-123456}
ROOT=$(cd "$(dirname "$0")/.." && pwd)
FAIL=0

ok() { printf '  ✅ %s\n' "$1"; }
bad() { printf '  ❌ %s\n' "$1"; FAIL=1; }
code_of() { # $1=url $2=token
  curl -s -m 5 ${2:+-H "Authorization: Bearer $2"} "$1" |
    python3 -c 'import sys,json;print(json.load(sys.stdin).get("code"))' 2>/dev/null
}

echo "[1] 端口"
for p in 8080 5173 8000; do
  ss -ltn 2>/dev/null | grep -q ":$p " && ok ":$p 在听" || bad ":$p 没起"
done

echo "[2] 后端接口"
T=$(curl -s -m 5 -X POST -d "username=$USER_NAME&password=$USER_PASS" "$BASE/api/auth/login" |
  python3 -c 'import sys,json;print(json.load(sys.stdin).get("data",{}).get("token",""))' 2>/dev/null)
[ -n "$T" ] && ok "登录拿到 token（${USER_NAME}）" || bad "登录失败，检查账号密码"

if [ -n "$T" ]; then
  for u in /api/forum/list?page=1\&size=3 /api/forum/types /api/campus/notices?page=1\&size=2 \
           /api/campus/library?page=1\&size=2 /api/notification/list?page=1\&size=2 /api/forum/announcement; do
    c=$(code_of "$BASE$u" "$T")
    [ "$c" = "200" ] && ok "$u" || bad "$u → code=$c"
  done
  # 参数非法必须 400（P0-3 回归）
  for u in /api/forum/detail?id=abc /api/forum/list?page=abc; do
    c=$(code_of "$BASE$u" "$T")
    [ "$c" = "400" ] && ok "坏参数返回 400：$u" || bad "坏参数 code=$c（应为 400）：$u"
  done
  # 未带 token 必须 401
  c=$(code_of "$BASE/api/forum/list?page=1")
  [ "$c" = "401" ] && ok "未登录访问被拦（401）" || bad "未登录访问 code=$c（应为 401）"
fi

echo "[3] 成绩服务与前端"
curl -s -m 5 "$GRADE/grade/api/health" | grep -q '"ok": *true' && ok "grade health" || bad "grade health"
c=$(curl -s -m 5 -o /dev/null -w '%{http_code}' "$FRONT/")
[ "$c" = "200" ] && ok "前端首页 200" || bad "前端首页 $c"

echo "[4] 数据卫生"
if command -v docker >/dev/null 2>&1; then
  q() { docker exec mysql8 mysql -uroot -proot -N -e "use test; $1" 2>/dev/null; }
  n=$(q 'select count(*) from db_topic;')
  [ -n "${n:-}" ] && ok "帖子总数 $n" || bad "连不上 MySQL 容器 mysql8"
  junk=$(q "select count(*) from db_topic where title in ('测试帖子','测试我是测试帖子','dasd','da da','sdaddsad','阿松大','捡来哦');")
  [ "${junk:-1}" = "0" ] && ok "首屏无遗留测试帖" || bad "还有 $junk 条测试帖，建议清理"
  orph_l=$(q 'select count(*) from db_topic_interact_like l left join db_topic t on t.id=l.tid where t.id is null;')
  orph_c=$(q 'select count(*) from db_topic_interact_collect c left join db_topic t on t.id=c.tid where t.id is null;')
  [ "${orph_l:-1}" = "0" ] && [ "${orph_c:-1}" = "0" ] && ok "无孤儿点赞/收藏" ||
    bad "孤儿数据：点赞 ${orph_l:-?} 条、收藏 ${orph_c:-?} 条"
else
  bad "没有 docker 命令，跳过数据库检查"
fi

echo "[5] 产物新鲜度"
JAR=$(find "$ROOT/my-project-backen/target" -maxdepth 1 -name '*.jar' -printf '%T@ %p\n' 2>/dev/null |
  sort -rn | head -1 | cut -d' ' -f2-)
if [ -n "$JAR" ]; then
  newer=$(find "$ROOT/my-project-backen/src" -name '*.java' -newer "$JAR" -print -quit 2>/dev/null)
  [ -z "$newer" ] && ok "jar 比源码新（$(basename "$JAR")）" || bad "源码比 jar 新（$newer），重新 mvn -DskipTests package"
else
  bad "target 下没有 jar，先 mvn -DskipTests package"
fi
[ -e "$ROOT/my-project-fronted/dist/index.html" ] && ok "前端 dist 已构建" || bad "前端没构建（npm run build）"

echo
[ "$FAIL" = "0" ] && echo "全部通过，可以演示。" || echo "有失败项，修完再来。"
exit "$FAIL"
