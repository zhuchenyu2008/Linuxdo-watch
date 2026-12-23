# 圆屏客户端实测

2026-12-23，国行 OPPO Watch X3（OWW261），Android 11，屏幕 466 × 466，密度 320 dpi，系统 WebView 83。安装包为 `dev.linuxdo.watch`，版本 `1.1.76-watch.2`（232），使用本机原签名覆盖更新。

## 已验证

- 单独绑定手表 Wi-Fi 的 32 位进程通过 DoH 获取 ECH 配置。服务端接受 ECH，直接读取真实 Linux.do 主题和楼层。USB 仅用于安装和诊断。
- 在同一进程里依次首次进入、点刷新、从列表顶部下拉，三次均获取 30 条主题，三次都记录到 Wi-Fi 绑定和 ECH 成功。下拉触发距离已按圆屏调整为 42 dp。
- 测试工具直接向腕读窗口分发点击和滑动事件。已检查列表、菜单、搜索、主题、正文图片和楼层操作栏。图片来自应用窗口，物理圆屏最外侧会裁去部分画面。测试时系统充电表盘覆盖在应用之上，未手工转动表冠。
- 在手表上用本地测试数据走通 LinDo 二维码编码、解码和过期检查。打开登录面板后也核实了防截屏标志。没有向站点发送测试口令。
- Kotlin 规则测试通过 46 项检查，包含身份变化、回复楼层、空草稿、分页和链接校验。Python 另有真机记录和失败条件测试。签名、ARMv7、JVM 和 DEX 检查通过。

## 登录限制及验证范围

在这台手表上打开原站登录网页会显示浏览器不受支持。页面只包含隐藏表单。手表端保留原网页入口，默认提供 LinDo 登录码图片和口令两种输入方式。由用户核对账号后，应用复用 LinDo 的一次性会话兑换逻辑，确认账号，并调用临时授权撤销流程。需要验证时由用户在站点页面完成。

尚未使用真实账号兑换登录或执行点赞、收藏、回复、关注、私信和发帖。没有核实手表输入法对所有长口令的支持，也没有测试文件传输、所有网络环境或长时续航。截图、账号数据和签名均未提交。此版本没有覆盖 LinDo 全部页面，例如实时聊天室、上传附件和多账号切换。

## 最终安装包的游客读帖记录

```text
op=list bits=32 wifi=true bound=true ech=true count=30 chars=0 stats={"resolver":"dns.alidns.com","echName":"cloudflare-ech.com","aCount":0,"list":200,"detail":0,"challenge":false}
op=detail bits=32 wifi=true bound=true ech=true count=20 chars=1277 stats={"resolver":"dns.alidns.com","echName":"cloudflare-ech.com","aCount":0,"list":200,"detail":200,"challenge":false}
op=floors replies=19
op=layout items=25 viewport=466x466
```

本地 APK 大小 42,825,470 字节。SHA-256 为 `21760d324480de510d627c3fcdc133dac77184d5db9df36830f7ab32c02c2bc3`。JVM 扫描了 2,420 个类、24,809 个方法，DEX 检查覆盖 4 个文件。测试后已移除临时测试包，保留 `dev.linuxdo.watch`。
