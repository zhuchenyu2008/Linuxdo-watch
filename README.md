# Linux.do 腕读

面向国行 OPPO Watch X3（OWW261）的 LinDo Android 移植。基于 [LinDo v1.1.76](https://github.com/lucaslus/LinDo/tree/7843543339b8be9c06046e0a9d30aebd9d63554e)，在手表本机运行 Android 客户端和 32 位 Rust 网络库。采用论坛的 Discourse 接口。没有中转服务、手机配套程序或订阅源。

## 在手表上使用

1. 手表连上可以访问互联网的 Wi-Fi，打开「Linux.do 腕读」。默认显示最新主题。
2. 点主题阅读正文和楼层。可用触屏滚动，支持标准旋转编码器事件，底部可加载更多楼层。
3. 点顶部「最新」打开菜单。可切到今日热门、刷新、登录、完成站点验证或进入「完整 LinDo」。登录后还有新帖、未读、关注。
4. 想看图片、搜索、收藏、回复或查看消息，可进入完整 LinDo。帖子页下方的「原帖与互动」会把当前主题交给 LinDo。「返回腕读」可切回圆屏阅读。完整模式为了容纳原版界面会缩小字号，部分控件在圆屏上操作较困难。

站点是否要求验证由 Linux.do 决定。遇到验证请在应用内操作。不要向任何人发送口令、二维码或 Cookie。手表版独立签名，请使用同一签名制作的 32 位包更新。

## 代码与构建

- [watch/WatchShell.kt](watch/WatchShell.kt) 实现圆屏导航，调用 LinDo 的 LinuxDoRepository 读取列表、话题和楼层，沿用原客户端的账号和验证逻辑。
- [native-ech](native-ech) 保留上游网络代码和 Cargo.lock。直接模式在选中的 TLS 连接接受 ECH 之后才发送论坛请求。Android 网关绑定物理网络，无有效句柄时终止该路径。
- [tools/prepare.py](tools/prepare.py) 从固定的上游提交生成隔离构建目录，应用手表配置和入口改动。不会改写上游仓库。
- [tools/verify_watch.py](tools/verify_watch.py) 只选择型号 OWW261，不会自动选择其他已连接的设备。

在 Windows 上准备 Python 3.11、Git、Docker Desktop、JDK 21、Gradle 8.13、Android SDK 36、Build Tools 35.0.0 和 36.0.0、Platform Tools。设置 JAVA_HOME 和 ANDROID_HOME，并将 Gradle 加入 PATH。首次构建会下载锁定的依赖，在本机 .lab 下创建测试签名。保留签名才能原位升级。该密钥只适合本地试用。

```powershell
python tools/build.py --native
python tools/verify_watch.py --install --read
```

仅修改界面时运行 `python tools/build.py`。成品为 `build/LinuxDoWatch-armv7.apk`。脚本按 ARMv7、签名、打包库一致性及上游 DEX 检查器校验。第二条命令会安装、唤醒屏幕并运行测试，只在接入目标手表后使用。该测试要求游客模式，会打开一篇有回复的公开帖子。已登录时请使用 `--launch` 代替 `--read`。应用不需要电脑持续连接。

## 诊断

ADB 的 WristRead 标签只输出本次测试的聚合状态。Wi-Fi 绑定、DoH 返回配置、ECH 成功、列表加载、帖子正文加载需要分别核对。一次握手可以承载多次 HTTP/2 请求。Linux.do 的 A 记录中可用地址数为零时，LinDo 还可选用 HTTPS 记录中的提示地址和内置候选地址。日志中没有论坛标题、正文、账号、完整地址或凭据。上游客户端自身的本地诊断与缓存遵循 LinDo 的实现。

见 [本次真机结果](docs/verification.md) 和 [来源与许可](NOTICE.md)。
