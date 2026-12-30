# 余组联调发布

推送到 `yu` 后在 [Actions](https://github.com/Yu696/CareLink/actions) 查看 CareLink Yu。向 `yu` 提 PR 只运行验证。

1. `verify` 在临时 MySQL 中执行 Flyway、导入虚构数据，运行 Maven 全量测试、前端构建和 Playwright。
2. `images` 将通过测试的两个 JAR 和网页分别打包到 GHCR，标签为完整提交 SHA。
3. 余组组长 `Yu696` 核对提交、工作流、迁移和镜像改动后，在 **Review deployments** 勾选 `yu-test` 并批准。分支已更新时请审批最新一次运行。
4. `deploy` 校验 SSH 主机密钥，服务器按摘要拉取镜像并核对 SHA。先备份 `carelink_yu`，再更新余组应用。Spring Boot 启动时校验并执行 Flyway。替换期间可能短暂不可用。
5. 健康检查使用虚构患者验证登录、读取身份、退出和令牌失效，并检查首页和内部路由隔离。请勿修改 `demo_patient` 的密码，除非同步更新服务器的演示凭据文件。

## 联调

通过有权限的 SSH 账号执行以下命令，再访问 [余组 Web](http://127.0.0.1:18082)。接口从同一地址的 `/api/v1/` 进入。模拟支付已开启。此环境仅使用虚构数据。

```sh
ssh -N -L 127.0.0.1:18082:127.0.0.1:18082 carelink
```

## 服务器维护

本项目复用服务器已有的 `carelink_data` 和 `carelink_discovery`，沿用原 MySQL、Redis、Nacos 与占位 Nginx。仅余组应用由 `carelink-yu` Compose 项目管理。Nacos 使用 `CARELINK` 分组、`carelink-yu` 专用账号，凭据和演示账号保存在服务器 `/opt/carelink/secrets/`。不要提交这些文件。

环境 `yu-test` 仅允许 `yu` 分支，要求 `Yu696` 审批。环境密钥为 `YU_HOST`、`YU_KNOWN_HOSTS`、`YU_DEPLOY_KEY`。部署账号只允许执行固定命令，镜像拉取使用当次任务的只读令牌。修改 `compose.yaml`、`smoke.py` 或 `release.sh` 后，管理员需在服务器复核并从本目录执行 `bash install.sh <部署公钥文件>`。工作流不会自行替换服务器特权脚本。

```sh
docker ps --filter label=com.docker.compose.project=carelink-yu
cd /opt/carelink/apps/yu
head -1 current.env
python3 smoke.py
# 仅管理员在确认数据库兼容且 previous.env 存在后执行
./release.sh --rollback
```

拉取或备份失败时保持原应用。更新失败时尝试恢复上一版容器，首次上线失败则停止新容器。备份位于 `/opt/carelink/backups/yu-*.sql.gz`，应用回退不会撤销 SQL。迁移需兼容旧版，恢复数据库前先评估新增数据。管理员应定期检查备份及镜像磁盘占用，并保留当前版和上一个成功版本。
