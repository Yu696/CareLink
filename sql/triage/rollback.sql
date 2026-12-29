-- 停新版本后、旧版恢复前执行。原表和权限以归档名称保留，归档名称已存在时不得覆盖。
RENAME TABLE exam_triage_queue TO exam_triage_queue_archive_08;
ALTER TABLE exam_doctor RENAME COLUMN triage_scope TO triage_scope_archive_08;
