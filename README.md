# Linux.do 腕读

面向国行 OPPO Watch X3（OWW261）的 LinDo Android 移植。基于 [LinDo v1.1.76](https://github.com/lucaslus/LinDo/tree/7843543339b8be9c06046e0a9d30aebd9d63554e)，在手表本机运行 Android 客户端和 32 位 Rust 网络库。手表通过 Discourse 接口直接读帖和互动。可选的 Android 手机应用「腕读配对」用于扫码登录。

## 在 X3 上使用

手表上的「Linux.do 腕读」和手机上的「腕读配对」都使用 Linux.do 黑白金三色圆标。打开「Linux.do 腕读」即可用手表的 Wi-Fi 浏览公开主题。登录、发帖、看通知和回复都在圆屏内完成。

| 从哪里进入 | 可以做什么 |
| --- | --- |
| 左上角三横线或「最新」 | 切换板块、最新、今日和本周热门，登录后可看新帖、未读、关注、收藏和通知 |
| 顶部放大镜 | 搜关键词，按标签浏览，或粘贴论坛主题链接 |
| 顶部刷新键 | 刷新当前列表或帖子。滚动到顶部再下拉也能刷新。列表停留在顶端并离开应用超过五分钟后，回到前台会自动更新 |
| 主题标题下方 | 回复主题或收藏首帖。点顶部省略号设置通知、定位楼层、查看解答或只看楼主 |
| 每层底部 | 点心形表态或撤销，收藏或取消收藏，直接回复这一层 |
| 楼层作者 | 查看资料、关注、发私信、引用、表态、只看作者，或在有权限时编辑自己的楼层 |
| 菜单 → 发帖 | 选板块、填写标签、标题和正文。预览中确认发送账号、目标和正文后才发出 |
| 菜单 → 我的 | 查看资料、关注的人、粉丝、历史、点赞、动态、收藏、待审核及私信。可写信、回信、归档和退出登录 |
| 菜单 → 外观与阅读 | 切换深浅色、字号、头像和图文模式。默认使用 LinDo 内置的 Linux.do 图标、金色强调色和分类色块 |

草稿在当前应用进程内按账号、主题和目标楼层区分。退回后可从原入口继续编辑，退出账号或进程被回收后草稿清除。发送结果未确认时请先刷新，检查已发送或待审核列表，避免重复发出。特殊话题以论坛显示的权限、积分和审核要求为准。

## 首次登录

手表显示二维码，手机扫描并授权。全程无需手动传图或复制口令。请使用「腕读配对」扫码，系统相机和原版 LinDo 不识别这种配对码。

1. 在 Android 11 或更高版本的 ARM64 手机上安装 `LinuxDoPair-arm64.apk`。它与原版 LinDo 可以共存，登录状态独立。首次打开「腕读配对」点「在应用内登录」。也可以用手机浏览器授权，回跳时选择「腕读配对」。
2. 手机和手表连接同一 Wi-Fi。在手表打开「Linux.do 腕读」→ 左上角菜单 → 登录。二维码有效期为 120 秒，保持此页打开。
3. 手机点「扫描手表二维码」，允许相机权限，对准自己的手表。手机会先检查加密连接。看到「已连接手表」后核对两边显示的六位码，一致时点「核对一致，授权手表」。
4. 手表收到授权后，在 60 秒内核对用户名，点「登录此账号」。如果账号不对，点「取消」。登录成功后手表可独立使用，之前点过的点赞、发帖等操作需要重新确认。

请勿转发配对码或扫描别人发来的图片。配对要求两台设备位于同一 IPv4 私网子网且允许互访。若使用访客网络，请切到允许互访的家庭 Wi-Fi。过期或离开页面后请重新生成。如遇论坛验证，先在相应设备上完成站点验证再试。

手机上的「腕读配对」可以直接覆盖安装更新，无需先卸载。连接检查失败时，若表上仍显示同一张码，可点「重新检查连接」。报错时只需反馈错误编号，无需分享二维码或口令。详见[配对提示和测试记录](docs/pairing.md)。

这台 X3 的系统 WebView 83 访问原站时会提示浏览器过旧。备用入口「其他方式」保留了导入 LinDo 登录码图片、粘贴口令和网页登录。

## 代码与构建

- [watch/WatchShell.kt](watch/WatchShell.kt) 实现圆屏导航，调用 LinDo 的 LinuxDoRepository 读取列表、话题和楼层，沿用原客户端的账号和验证逻辑。
- [phone/PhoneShell.kt](phone/PhoneShell.kt) 处理手机登录、扫码和确认。[watch/WatchPairProtocol.kt](watch/WatchPairProtocol.kt) 实现双方共用的单次配对协议。
- [native-ech](native-ech) 保留上游网络代码和 Cargo.lock。直接模式在选中的 TLS 连接接受 ECH 之后才发送论坛请求。Android 网关绑定物理网络，无有效句柄时终止该路径。
- [tools/prepare.py](tools/prepare.py) 从固定的上游提交生成隔离构建目录，应用手表配置和入口改动。不会改写上游仓库。
- [tools/verify_watch.py](tools/verify_watch.py) 只选择型号 OWW261，不会自动选择其他已连接的设备。

在 Windows 上准备 Python 3.11、Git、Docker Desktop、JDK 21、Gradle 8.13、Android SDK 36、Build Tools 35.0.0 和 36.0.0、Platform Tools。设置 JAVA_HOME 和 ANDROID_HOME，并将 Gradle 加入 PATH。首次构建会下载锁定的依赖，在本机 .lab 下创建测试签名。保留签名才能原位升级。该密钥只适合本地试用。

```powershell
python tools/build.py --native
python tools/build.py --phone
python -m unittest discover -s tools -p 'test_*.py' -v
python tools/verify_watch.py --install --read
```

手表包为 `build/LinuxDoWatch-armv7.apk`。已有 32 位网络库时可用 `python tools/build.py` 重编。手机包为 `build/LinuxDoPair-arm64.apk`，使用上游 ARM64 网络库，可独立构建。脚本检查两端的 ABI、签名、打包库一致性和 DEX。最后一条命令会安装手表包、唤醒屏幕并运行测试，只在接入目标手表后使用。该测试要求游客模式，会打开一篇有回复的公开帖子。已登录时请使用 `--launch` 代替 `--read`。应用不需要电脑持续连接。

## Linux-do
- Linux.do 一个优秀的平台

## 诊断

ADB 的 WristRead 标签只输出本次测试的聚合状态。Wi-Fi 绑定、DoH 返回配置、ECH 成功、列表加载、帖子正文加载需要分别核对。一次握手可以承载多次 HTTP/2 请求。Linux.do 的 A 记录中可用地址数为零时，LinDo 还可选用 HTTPS 记录中的提示地址和内置候选地址。日志中没有论坛标题、正文、账号、完整地址或凭据。上游客户端自身的本地诊断与缓存遵循 LinDo 的实现。

见 [手表版 2 实测](docs/round-ui.md)、[第一版网络验证](docs/verification.md) 和 [来源与许可](NOTICE.md)。
