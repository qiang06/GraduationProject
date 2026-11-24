-- p6：在线图书馆站内阅读（PDF 文件 + 阅读进度）
-- 只执行一次。执行前会自动建 db_library_resource_bak_p6 备份表。
-- 站内阅读只托管管理员上传的 PDF（公版/自有资源），外链模式仍然保留。

CREATE TABLE db_library_resource_bak_p6 AS SELECT * FROM db_library_resource;

ALTER TABLE db_library_resource
  ADD COLUMN file_url varchar(255) DEFAULT NULL AFTER url,
  ADD COLUMN file_size bigint DEFAULT NULL AFTER file_url,
  ADD COLUMN file_type varchar(16) DEFAULT NULL AFTER file_size;

CREATE TABLE IF NOT EXISTS db_library_progress (
  id int NOT NULL AUTO_INCREMENT,
  uid int NOT NULL,
  rid int NOT NULL,
  page int NOT NULL DEFAULT 1,
  total_pages int NOT NULL DEFAULT 0,
  percent int NOT NULL DEFAULT 0,
  update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_library_progress_uid_rid (uid, rid),
  KEY idx_library_progress_recent (uid, update_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
