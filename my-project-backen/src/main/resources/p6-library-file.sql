-- p6：在线图书馆站内阅读（PDF 文件 + 阅读进度）
-- 只执行一次。执行前会自动建 db_library_resource_bak_p6 备份表。
-- 站内阅读只托管管理员上传的 PDF（公版/自有资源），外链模式仍然保留。
--
-- 定位：p5 建的 db_library_resource 只能存站外 url，点「查看」是跳到豆瓣/慕课。
-- 站内阅读要解决两件事：
-- 1) 资源本身托管在 MinIO 上（管理员在 /admin/campus 上传 PDF / EPUB，≤50MB），
--    所以资源表要记文件路径、字节数、文件类型；文件流走 /api/campus/library/{id}/file
--    （登录校验 + Range 分段），不要走 /images/**，否则谁都能直接下载。
-- 2) 阅读进度要能「继续阅读」，于是新增 db_library_progress，(uid,rid) 唯一。
-- 坑：上面的 CREATE TABLE 没加 IF NOT EXISTS，重复执行会因为备份表已存在而报错，所以只能跑一次。

-- 备份：先快照资源表再 ALTER，上传过的文件在 MinIO 里不会丢，但列被改坏就只能靠这张表回滚
CREATE TABLE db_library_resource_bak_p6 AS SELECT * FROM db_library_resource;

-- 三个新列都允许 NULL：老数据（只有外链、没上传文件）升级后自然为 NULL，前端据此决定是否显示「在线阅读」
ALTER TABLE db_library_resource
  ADD COLUMN file_url varchar(255) DEFAULT NULL AFTER url, -- MinIO 相对路径（/library/xxx.pdf），前端拼 /api/campus/library/{id}/file 播放
  ADD COLUMN file_size bigint DEFAULT NULL AFTER file_url, -- 文件字节数，详情页显示「2.0 MB」，也用于进度条前的体积提示
  ADD COLUMN file_type varchar(16) DEFAULT NULL AFTER file_size; -- 'pdf' / 'epub'，前端据此选 PDF.js 还是 epub.js 渲染器

-- 阅读进度表：一个用户对一本书只有一行，翻页时 upsert 覆盖
CREATE TABLE IF NOT EXISTS db_library_progress (
  id int NOT NULL AUTO_INCREMENT,                                                   -- 自增主键，业务上不用它定位，靠 (uid,rid)
  uid int NOT NULL,                                                                 -- 用户 id
  rid int NOT NULL,                                                                 -- 资源 id，指向 db_library_resource.id
  page int NOT NULL DEFAULT 1,                                                      -- 当前页；PDF 是页码，EPUB 是 locations 位置序号，默认第 1 页
  total_pages int NOT NULL DEFAULT 0,                                               -- 总页数/总位置数；EPUB 要等 locations 生成后才有值，所以默认 0
  percent int NOT NULL DEFAULT 0,                                                   -- 百分比，由服务端按 page/total_pages 算好存，避免前端各自算法不一致
  update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP, -- 「继续阅读」按它倒序取最近一本，ON UPDATE 自动维护
  PRIMARY KEY (id),                                                                  -- 单列主键
  UNIQUE KEY uk_library_progress_uid_rid (uid, rid),                                 -- 唯一键是 upsert 的前提：INSERT ... ON DUPLICATE KEY UPDATE 靠它判重
  KEY idx_library_progress_recent (uid, update_time)                                 -- 「继续阅读」查询：where uid=? order by update_time desc limit 1
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;                  -- 纯数值表，utf8mb4 只是与同库其余表统一
