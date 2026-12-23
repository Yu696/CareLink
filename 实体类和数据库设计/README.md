# 李组 · 实体类与数据库脚本

本组负责医技目录、检查执行、仪器、队列、药房审核、库存、发药与 AI 记录。

## 目录

| 路径 | 内容 |
| --- | --- |
| `docs/01_李组实体类与数据库设计.md` | 实体、字段、枚举、仪器状态接口 |
| `docs/02_字段适配度分析.md` | 与 develop、第二组精细化稿的字段对照 |
| `docs/03_相对develop实体类修改说明.md` | 相对联合设计的修改说明 |
| 仓库根目录 `sql/01_li_schema.sql` | 建库建表 |
| 仓库根目录 `sql/02_li_seed.sql` | 演示数据 |
| 仓库根目录 `sql/03_li_migrate_equipment_state.sql` | 已建 `state` 列的库改回 `on_duty` |
| 仓库根目录 `src/main/java/com/carelink/li/` | Java 实体、状态接口、跨组只读 DTO |

## 仪器状态

`MedicalEquipment` 沿用联合设计字段：

- `onDuty`：是否在岗，布尔值
- `equipState`：`IDLE` 空闲 / `BUSY` 执行中 / `MAINTENANCE` 维修

`MedicalEquipment` 实现 `EquipmentStateView`，状态查询与更新见设计文档第 6 节。接口返回 `onDuty`，与跨组契约保持一致。

## 建库

在仓库根目录执行：

```sql
SOURCE sql/01_li_schema.sql;
SOURCE sql/02_li_seed.sql;
```
