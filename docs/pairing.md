# 手机扫描手表登录

2026-12-23，版本 `1.1.76-watch.3`（233）。手表为 OPPO Watch X3（OWW261），Android 11，466 × 466。使用步骤见 [README](../README.md#首次登录)。

## 为什么需要腕读配对

测试时以游客身份向 Linux.do 的 `/user-api-key/device.json` 申请 `read,write`，返回 HTTP 403 和 `invalid_access`。该结果只代表此次请求。[Discourse 设备授权实现](https://github.com/discourse/discourse/blob/main/app/services/user_api_key/device_auth.rb)还将 LinDo 跨设备登录使用的 `one_time_password` 列为该流程不允许的权限。因此本版在手机上沿用 [LinDo 的授权实现](https://github.com/lucaslus/LinDo/blob/7843543339b8be9c06046e0a9d30aebd9d63554e/composeApp/src/commonMain/kotlin/do_/linux/lindo/core/network/LinDoNetworkStack.kt)，由用户在手机和手表上分别确认。

## 配对过程

- 手表在 Wi-Fi 的私网 IPv4 地址上临时监听。二维码包含配对版本、地址、端口、证书指纹和随机票据，不含账号或论坛口令。显示页面启用防截屏，离开页面、停止显示应用或超时都会关闭配对。密钥在 AndroidKeyStore 中临时创建，结束时清除。进程被强制终止时，下一次配对会回收遗留的配对密钥。
- 手机只接受同一私网子网的目标。双方显示相同的六位核对码。用户在手机确认后，手机通过 TLS 1.3 检查证书指纹，手表校验随机票据。双方完成检查后才向论坛申请 LinDo 一次性登录凭据。凭据通过局域网发到手表，未收到回执时手机会尝试撤销临时授权。
- 配对邀请最多有效 120 秒，成功接收一次后停止监听。手表最多保留待确认内容 60 秒。用户在表上确认账号后，手表才向 Linux.do 兑换登录并检查返回的账号。取消或超时会清除待确认内容。二维码和核对码都应仅供本人当面使用。

## 验证记录

| 检查 | 结果 |
| --- | --- |
| 两端构建 | 手表 ARMv7、手机 ARM64 的签名、网络库、JVM 和 DEX 校验通过 |
| 手表扫码页面 | 通过真实菜单进入登录，验证防截屏与临时密钥，按返回后确认密钥已清除。以表上 311 × 311 像素规格生成的测试二维码可被解码，每个模块 6 像素 |
| 局域网传输 | 电脑运行配对端同一份传输代码，与 X3 实机完成 TLS 连接、模拟内容接收和回执。没有使用真实凭据 |
| 离线测试 | Kotlin 规则测试 46 项通过。配对测试覆盖正常交付、证书不匹配、票据不匹配、邀请失效、超长内容和无效内容。Python 测试通过 |
| 手表独立读帖 | 新版安装后，32 位进程绑定 Wi-Fi，通过 DoH 获取配置并完成 ECH。列表和详情均返回 HTTP 200，加载 30 条主题，实测话题包含首帖和 5 条回复 |

尚未在实体手机上测试相机、授权回跳及真实账号的完整登录流程。没有用真实账号点赞、收藏、回复或发帖。站点可能要求额外验证，访客网络的设备隔离也会影响配对。

## 本次本地安装包 SHA-256

| 文件 | SHA-256 |
| --- | --- |
| `LinuxDoPair-arm64.apk` | `86B512248381578C494C89472DDCCA43A884EBEFC83A6ED6C0C9C5528F42ACDB` |
| `LinuxDoWatch-armv7.apk` | `E49CE24D76D526CFBD041CBBA503E9F9C628C31FA4D9B155BED7FA24B716A6C9` |

使用本机开发签名。APK、签名密钥、设备信息日志及账号数据均未提交。
