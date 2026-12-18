<div align="center">

![红果TV 图标](kotlin-tv/docs/app图标-i.webp)

# 红果TV

### 在电视上，安静地看完一整部短剧。

**红果TV，不止于红果**　｜　小体积，大容量

<sub>原生 Kotlin · Jetpack Compose · Media3 / ExoPlayer · QuickJS　｜　单包约 6 MB</sub>

 

![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?logo=kotlin\&logoColor=white)

![Android TV](https://img.shields.io/badge/Platform-Android%20TV-3DDC84?logo=android\&logoColor=white)

![minSdk](https://img.shields.io/badge/minSdk-23%20%28Android%206%29-blue)

![License](https://img.shields.io/badge/License-GPL--3.0-orange)

 

**[下载安装](#下载)　·　[浏览界面](#界面一览)　·　[与众不同之处](#它与众不同的地方)**

</div>

![红果TV 首页](kotlin-tv/docs/首页.jpg)

<p align="center"><sub>首页 · 开机即进推荐流，五向键选剧</sub></p>

---

## 装一次，然后一直进化

红果TV 把界面写在安装包里，把**会变的部分**交给一份云端下发的 `main.js`——目录、详情、播放地址、弹幕、账号，全部在设备本地由脚本执行。

接口改了、解析换了、加了新页面，**推一次脚本就行，电视上不用升级**。这是这个项目唯一重要的设计决定。

<table><tr><td style="vertical-align:top"><p><strong>🎬　打开就看</strong>

开机直达推荐流，不用在层层菜单里翻找</p></td><td style="vertical-align:top"><p><strong>🎮　全程五向键</strong>

选剧、翻页、输验证码、调弹幕，一个遥控器走完</p></td><td style="vertical-align:top"><p><strong>⚡　首屏不等网</strong>

有缓存直接上屏，零请求；切走后才静默刷新</p></td></tr><tr><td style="vertical-align:top"><p><strong>🔄　脚本热更新</strong>

改接口不动安装包，最长 5 分钟自动换上新脚本</p></td><td style="vertical-align:top"><p><strong>🛡️　失败也能活</strong>

六路竞速取清单，逐项校验，坏了回退旧版</p></td><td style="vertical-align:top"><p><strong>📺　为电视而生</strong>

大屏布局、清晰焦点，不依赖触摸和鼠标</p></td></tr></table>

## 下载

### 正式版

<!-- OFFICIAL_RELEASE_INFO_START -->
- **当前版本：2.2.6**（versionCode：2026121301）
- 应用包名：`com.x.hongguotv`
- [下载正式版 APK：HongguoTV-2.2.6.apk](https://github.com/xycvip/AppDownload/releases/download/hongguotv-v2.2.6/HongguoTV-2.2.6.apk)
- [查看正式版 2.2.6 发布说明](https://github.com/xycvip/AppDownload/releases/tag/hongguotv-v2.2.6)
<!-- OFFICIAL_RELEASE_INFO_END -->

### 测试版

<!-- TEST_RELEASE_INFO_START -->
- **当前版本：0.0.157**（versionCode：157）
- 应用包名：`com.x.hongguotv.bate`
- [下载测试版 APK：HongguoTV-0.0.157.apk](https://github.com/xycvip/HongGuoTV/releases/download/hongguotv-bate-v0.0.157/HongguoTV-0.0.157.apk)
- [查看测试版 0.0.157 发布说明](https://github.com/xycvip/HongGuoTV/releases/tag/hongguotv-bate-v0.0.157)
<!-- TEST_RELEASE_INFO_END -->

> 两个包名不同，可以同时装，版本号各自独立。测试版是调试用的，可能会有严重 BUG，不要下载。

## 界面一览

<p align="center"><sub>每一屏都为遥控器而设计。五向键走完全部流程——选剧、翻页、输验证码、调弹幕，不用触摸，也不用鼠标。</sub></p>

<table><tr><td><p><strong>首页 · 正在热播</strong>
<img src="kotlin-tv/docs/首页.jpg" alt="首页" width="420" style="display:block;max-width:100%;height:auto;object-fit:contain"></p></td><td><p><strong>剧场 · 分类点播</strong>
<img src="kotlin-tv/docs/剧场.jpg" alt="剧场" width="420" style="display:block;max-width:100%;height:auto;object-fit:contain"></p></td></tr><tr><td><p><strong>排行榜 · 每日更新</strong>
<img src="kotlin-tv/docs/排行榜.jpg" alt="排行榜" width="420" style="display:block;max-width:100%;height:auto;object-fit:contain"></p></td><td><p><strong>设置 · 播放与画面</strong>
<img src="kotlin-tv/docs/设置.jpg" alt="设置" width="420" style="display:block;max-width:100%;height:auto;object-fit:contain"></p></td></tr><tr><td><p><strong>搜索 · 屏幕键盘</strong>
<img src="kotlin-tv/docs/搜索.jpg" alt="搜索" width="420" style="display:block;max-width:100%;height:auto;object-fit:contain"></p></td><td><p><strong>投播 · 扫码推屏</strong>
<img src="kotlin-tv/docs/投播.jpg" alt="投播" width="420" style="display:block;max-width:100%;height:auto;object-fit:contain"></p></td></tr></table>

<p align="center"><b>应用入口</b>　<sub>桌面图标与电视横幅</sub></p>

<p align="center">
<img src="kotlin-tv/docs/app图标-i.webp" alt="红果TV 桌面图标" width="96" style="display:block;margin:0 auto">
</p>

<p align="center">
<img src="kotlin-tv/docs/横幅-i.webp" alt="红果TV 电视横幅" width="420" style="display:block;margin:0 auto;max-width:100%;height:auto">
</p>

## 它与众不同的地方

<p align="center"><sub>有些功能你未必天天用，但用过一次就会记住。</sub></p>

<table>
  <tr>
    <td width="50%" valign="top"><b>💠　信标：既是 Logo，也是状态灯</b><br><br><sub>顶栏那枚四叶灯，是品牌标识，也是首页、搜索、播放、剧场四项接口的实时状态。检测时旋转，平时呼吸；点一下，可在「推荐放映」与「链路诊断」之间切换。</sub></td>
    <td width="50%" valign="top"><b>🎬　双播放器无感连播</b><br><br><sub>第二个播放器在隐藏画面里把下一集渲染出首帧，正片播完直接接管。没有黑屏，没有「正在解析」，衔接几乎察觉不到。</sub></td>
  </tr>
  <tr>
    <td width="50%" valign="top"><b>🟩　绿屏自动降档</b><br><br><sub>渲染前就识别会绿屏的1080p 片源，自动降到能正常播放的分辨率，下一集自动恢复默认分辨率。绿块从不出现在画面上，也不用你手动调清晰度。如果视频本身只有一个分辨率，会降档失败给于提示。</sub></td>
    <td width="50%" valign="top"><b>📡　投播</b><br><br><sub>扫码把手机里的分享文案推到电视播放。二维码做成登机牌票根的样子，远距离也一眼看清。</sub></td>
  </tr>
  <tr>
    <td width="50%" valign="top"><b>🚀　应用直达</b><br><br><sub>把电视上的任意 App 塞进顶栏，一键唤起 TVBox 之类，退出后回到红果 TV。次序、显隐、名字都能自己定。</sub></td>
    <td width="50%" valign="top"><b>⌨️　搜索：屏幕 + 原生双键盘</b><br><br><sub>系统输入法和自带屏幕键盘随时切，支持拼音首字母。没有输入法的电视也能正常搜片。</sub></td>
  </tr>
  <tr>
    <td width="50%" valign="top"><b>🔁　账号双向同步（实验性）</b><br><br><sub>手机与电视的收藏、历史、预约双向合并。首次可选覆盖方向，之后自动按双向同步走。</sub></td>
    <td width="50%" valign="top"><b>📦　一个包，不分 32 / 64 位</b><br><br><sub>32 位和 64 位处理器装的是同一个 APK，不用挑架构。完整功能压到约 5 MB。</sub></td>
  </tr>
</table>

## 工程结构

| 模块               | 职责                                                |
| ---------------- | ------------------------------------------------- |
| `app`            | Compose 界面、页面导航、播放器、遥控器焦点、账号与设置                   |
| `core`           | 内容仓库、网络（DNS / 连接池 / 重试）、脚本清单与更新、书架历史、备份           |
| `playback-js`    | QuickJS 运行时、脚本落盘与校验、JS 门面（目录 / 详情 / 取流 / 账号 / 弹幕） |
| `playback-media` | MP4 解析、加密样本处理、远程 seek、断点重试                        |
| `playback-api`   | `StreamInfo` / `StreamSource` 抽象，播放器只认这一层         |

## 目前播放能力
为播放准备了四层容灾：30 条取流接口（V5 播放器 10 条 + Ht 单集 10 条 + Ht 批量 10 条）按优先级串行轮换，任一失败自动切下一条；10 个 host 独立计数，连续失败 2 次自动冷却 5 分钟，到期恢复，且单条 host 网络不可达时会跳过、不影响后续备用线路。另有 9 条批量预取接口闲时预热、失败静默。每集片源有 6 类候选地址（main_url + backup_url_1/2/3 + backup_url_list，共 6 类）播放前探活 + 过期校验，坏地址剔除、优先标准编码。地址过期时自动清缓存、重新签名取流；接口 / 线路 / host / 地址四层失败全自动切换，无需手动操作。

## 导航由你，边界由我

设置里的「布局」，是一块留给你自己的地方：顶栏的顺序、显隐、名字，都能按习惯重排，最常用的往上挪，不用的收起来。只有首页和设置固定不动——它们是回家的路，任何时候都得在。

「应用直达」则把这条导航栏变成了入口。电视上装的任意 App 都能塞进顶栏，起个顺口的名字，一键唤起，看完按返回就回到红果 TV，像把散落在系统各处的图标收进同一个抽屉。

<br>

**也有过「什么都有」的念头。**

别的站源、直播，都认真想过集成进来，一个 App 看全部。想了很久，最后还是放下了。红果短剧就做红果短剧该做的事——把短剧做到省心、做到跟手，已经够占满一台电视的光阴。直播与影视，市面上早有非常成熟、非常棒的产品，它们在这一件事上花的气力，远不是顺手加个入口能追上的。

既然如此，与其勉强把别人做得更好的东西塞进来，不如把门打开：需要时一键就到，看完一键回来。这大概就是「应用直达」存在的理由——**不贪多，但去哪儿都近。**

## 来源与许可

本项目派生自 [N3urda/hongguoTV](https://github.com/N3urda/hongguoTV)，部分媒体处理与签名算法
移植自 [woshishiq1/drpys](https://github.com/woshishiq1/drpys)。界面、网络与业务脚本已由本项目重新实现，
相关著作权归原作者所有。

本项目以 **GPL-3.0** 开源，全文见 [LICENSE](LICENSE)。

## 免责声明

本项目是个人开发和维护的非官方客户端，用于学习研究与个人技术交流，与红果短剧及其运营主体不存在隶属、合作、代言或官方授权关系。项目名称及文中涉及的第三方名称、商标，仅用于说明适配对象，不代表官方认可。

- **第三方接口与内容**：本项目通过红果相关第三方接口获取内容，接口及相关服务由对应平台控制。视频、图片、文字等内容的著作权及其他权利归各自权利人所有；本项目的开源许可证仅适用于相应代码，不授予任何第三方内容或服务的使用权。
- **使用边界**：使用者应遵守适用法律法规、平台服务条款及权利人的授权要求。请勿利用本项目绕过付费、访问权限或其他保护措施，也不得用于未经授权的内容下载、复制、传播、商业经营或其他侵权行为。"学习研究"不代表可以免除相关义务与责任。
- **服务与账号风险**：第三方接口可能随时变更、限制或停止服务，本项目不保证内容的准确性、完整性、可用性及持续维护。使用非官方客户端可能出现播放失败、数据同步异常或账号访问受限，请自行评估后使用。
- **责任范围**：本项目按现状提供，不作额外保证。在适用法律允许的范围内，开发者不对因使用或无法使用本项目造成的损失承担责任；本声明不排除或限制依法不能免除的责任。
- **权利反馈**：如权利人认为本项目涉及侵权或不当使用，请通过 [Issue](https://github.com/xycvip/HongGuoTV/issues) 提供相关说明和权属依据，维护者将在核实后及时处理，包括移除相关内容或停用相关功能。请勿在公开反馈中提交账号凭据或其他敏感信息。
