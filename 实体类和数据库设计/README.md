# 李组 · 实体类与数据库脚本

本组负责医技目录、检查执行、仪器、队列、药房审核、库存、发药与 AI 记录。

## 目录

| 路径 | 内容 |
| --- | --- |
| `docs/01_李组实体类与数据库设计.md` | 实体、字段、枚举、仪器状态接口 |
| `docs/02_字段适配度分析.md` | 与 develop、第二组精细化稿的字段对照 |
| `docs/03_相对develop实体类修改说明.md` | 相对联合设计的修改说明 |
| 仓库根目录 `sql/01_li_schema.sql` | 空开发库建库建表，含 `DROP TABLE` |
| 仓库根目录 `sql/02_li_seed.sql` | 演示数据，主键由脚本显式写入 |
| 仓库根目录 `sql/03_li_migrate_equipment_state.sql` | 已建 `state` 列的库改回 `on_duty` |
| 仓库根目录 `sql/04_li_schema_deploy.sql` | 部署建表，不含 `DROP TABLE` |
| 仓库根目录 `sql/05_li_migrate_drop_auto_increment.sql` | 已建表且主键仍自增时去掉 `AUTO_INCREMENT` |
| 仓库根目录 `src/main/java/com/carelink/li/` | Java 实体、状态接口、跨组只读 DTO |

## 主键

16 张表的 `id` 均为 `BIGINT`，由服务端按 MyBatis-Plus `ASSIGN_ID` 生成，数据库不使用 `AUTO_INCREMENT`。实体类已标注 `@TableName` 与 `@TableId(type = IdType.ASSIGN_ID)`。当前仓库尚未加入 Maven 工程，单独用 `javac` 编译时需要把 `mybatis-plus-annotation` 放到 classpath。

## 仪器状态

`MedicalEquipment` 沿用联合设计字段：

- `onDuty`：是否在岗，布尔值
- `equipState`：`IDLE` 空闲 / `BUSY` 执行中 / `MAINTENANCE` 维修

`MedicalEquipment` 实现 `EquipmentStateView`，状态查询与更新见设计文档第 6 节。接口返回 `onDuty`，与跨组契约保持一致。

## 建库

空开发库在仓库根目录执行：

```sql
SOURCE sql/01_li_schema.sql;
SOURCE sql/02_li_seed.sql;
```

`sql/01_li_schema.sql` 会先 `DROP TABLE`，只能用于空库。已有数据的库改用：

```sql
SOURCE sql/04_li_schema_deploy.sql;
```

若库是按旧版脚本建出、主键仍为 `AUTO_INCREMENT`，再执行 `sql/05_li_migrate_drop_auto_increment.sql`。该脚本会临时关闭外键检查，避免修改被引用主键时报 ERROR 1833，结束后恢复检查。迁移不改已有主键值；演示数据里的小号 ID 只用于本地演示，业务代码不要写死这些 ID。业务插入由服务端生成 ID。
