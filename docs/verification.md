# OPPO Watch X3 原生论坛阅读验证

2026-12-23，国行 OWW261，Android 11 / API 30，466 × 466，系统 WebView 83。应用包名 `dev.linuxdo.watch`，版本 1.1.76（231），主 ABI 为 `armeabi-v7a`，安装和进程位数均已核实。

## 结果

| 检查 | 实测 |
| --- | --- |
| 独立网络 | 帖子列表和详情请求均绑定到手表 Wi-Fi 网络，未使用手机配套应用或电脑转发 |
| DoH | 阿里云解析器返回了 ECH 配置。Linux.do 的 A 记录里符合上游筛选条件的地址数为 0，因此保留了上游对 HTTPS 提示和备用地址的支持 |
| ECH | 选中的上游连接报告服务器已接受 ECH。拒绝 ECH 的连接在发出论坛请求前终止 |
| 列表 | 原生主题接口返回 HTTP 200，解析到 30 条主题 |
| 阅读 | 话题详情接口返回 HTTP 200，首帖可读文字长度 142，收到 20 层，含 19 条非系统回复 |
| 布局 | 圆屏阅读视图完成 Compose 布局，视口 466 × 466，含 27 个组件项，并非 27 个楼层 |
| 稳定性 | 前两次启动分别拿到 30 条主题。最后一次通过直接打开讨论的游客检查同时验证了列表和详情 |
| 构建 | Rust 离线回归 64 项通过，Android Release 构建成功，v3 签名验证及上游 JVM / DEX 检查通过 |

手表通过 USB 连接电脑用于安装、启动和读取诊断。手机没有关机，验证独立性的依据是实际连接的网络句柄、套接字绑定和网络类型。没有使用登录凭据、自动化真人验证、代理服务器或第三方内容源。

首轮精简版直接请求帖子 JSON 曾收到 HTTP 403 和站点验证提示。上表记录的是换用 LinDo 本身的 Android 请求栈后，最终安装的版本在同一手表上的结果。它不能保证换网后不再触发验证。未验证蜂窝网络、账号登录、收藏、发帖、点赞、私信和长时续航。充电覆盖层遮挡了视觉检查，布局记录只能确认界面已生成，尚未逐项核实实物触控、表冠和完整模式的体验。

## 可复核的脱敏记录

```text
op=list bits=32 wifi=true bound=true ech=true count=30 chars=0 stats={"resolver":"dns.alidns.com","echName":"cloudflare-ech.com","aCount":0,"list":200,"detail":0,"challenge":false}
op=detail bits=32 wifi=true bound=true ech=true count=20 chars=142 stats={"resolver":"dns.alidns.com","echName":"cloudflare-ech.com","aCount":0,"list":200,"detail":200,"challenge":false}
op=floors replies=19
op=layout items=27 viewport=466x466
```

本地测试包大小 42,579,700 字节。APK SHA-256 为 `1958142bd48b10c268b9877170f960b2f7b6d8139cafd42439d7c5db958bda7a`。原生库 SHA-256 为 `66113c6ce40c6561bd8af9bd05b73c99ae344741104ff0e342ee4fb38124d270`。用另一把签名密钥重建后的 APK 摘要会改变。
