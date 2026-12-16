# Worker 部署后验证清单

部署来源必须取仓库 backend/src/index.js 对应提交，核对行数和关键标记 x-app-access-password 与 /api/auth。

1. 未知路由返回 404 和 code NOT_FOUND。
2. 错误密码调用 /api/auth 返回 401 和 code AUTH_FAILED。
3. 正确配置在 App 内验证通过。
4. 真实生成一段成功并可播放。
5. 记录部署版本标识和验证时间，不记录任何秘密。
