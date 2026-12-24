<div align="center">

![红果TV 图标](kotlin-tv/docs/app图标-i.webp)

# 红果TV

### 手机、平板、电视与电视盒子，都能舒舒服服看短剧

**一部短剧，随时开看；一块屏幕，各有各的体验。**

<!-- OFFICIAL_RELEASE_LINKS_START -->
<p>
  <a href="https://github.com/xycvip/AppDownload/releases/download/hongguotv-v2.3.2/HongguoTV-2.3.2.apk">📥 下载正式版</a>
  ·
  <a href="https://github.com/xycvip/AppDownload/releases/tag/hongguotv-v2.3.2">查看更新说明</a>
  ·
  <a href="https://github.com/xycvip/HongGuoTV/issues">反馈问题</a>
</p>
<!-- OFFICIAL_RELEASE_LINKS_END -->

![Android](https://img.shields.io/badge/Android-6.0%2B-3DDC84?logo=android&logoColor=white)
![手机与电视](https://img.shields.io/badge/适用设备-手机%20%7C%20平板%20%7C%20电视-blue)
![License](https://img.shields.io/badge/License-GPL--3.0-orange)

</div>

---

## 关于红果TV

红果TV 是一款面向 Android 手机、平板、智能电视和电视盒子的红果短剧第三方客户端。

它既照顾手机上的触屏操作，也认真考虑电视上的遥控器体验：手机端注重页面浏览、手势操作与视觉观感；电视端注重大屏布局、清晰焦点和遥控器操作。不是把一个界面简单放大或缩小，而是让不同设备都能用得顺手。

我们希望它保持轻巧、清爽，把心思放在找剧、看剧和连续观看这些真正重要的事情上。

## 手机端：好看，也要好用

本次版本重点完善手机端体验。首页、内容浏览、详情、个人页面和底部导航都围绕手机竖屏使用习惯进行设计，让手机用户也能拥有完整、自然的使用体验。

手机端 UI 的视觉风格与交互设计，参考了我们非常欣赏的 Android 项目 [OOIUa/hongguo-android](https://github.com/OOIUa/hongguo-android)。在欣赏其界面审美与设计思路的同时，结合红果TV自身的功能和产品方向进行调整与实现。

手机端主要体验包括：

- **沉浸式内容浏览**：更适合手机的首页与内容发现方式，浏览短剧更直接。
- **清晰的页面导航**：底部导航与页面层级围绕触屏操作设计。
- **剧集与个人内容管理**：历史、收藏、预约等内容更方便查找。
- **分享识别**：粘贴短剧分享文案或链接，识别剧名与集数，匹配后可直接打开。
- **离线缓存**：支持下载任务管理，网络不方便时也能继续观看已缓存内容。
- **后台播放与画中画**：支持通知栏、锁屏播放控制及画中画能力。

## 电视端：坐在沙发上，遥控器就够了

电视端延续大屏使用习惯，界面布局清晰，焦点反馈明确。选剧、搜索、切换分类、选择集数和调整播放设置，都尽量通过遥控器完成。

- **为大屏整理的内容布局**：海报、标题和信息在电视上更容易辨认。
- **遥控器操作**：方向键、确认键和返回键即可完成主要操作。
- **电视搜索**：提供屏幕键盘，不依赖触摸屏。
- **扫码投播**：可通过手机扫码，将短剧分享内容发送到电视播放。
- **应用直达**：可将常用电视应用放到导航入口，减少来回寻找。
- **布局自定义**：按自己的习惯调整常用入口的顺序与显示方式。

## 看剧体验

### 连续播放

支持自动连播与双播放器无缝接续。提前准备下一集画面，尽量减少切集时的等待和黑屏，让追剧过程更连贯。

### 弹幕与播放控制

支持弹幕显示及相关效果设置，也提供倍速播放、选集和播放手势等常用控制。手机触屏与电视遥控器均有对应的操作方式。

### 清晰度与线路切换

播放时可根据可用片源选择清晰度。遇到线路异常时会尝试切换可用线路，减少手动寻找播放地址的麻烦。

### 收藏、历史与账号

支持登录及个人内容管理，可使用收藏、观看历史和预约等功能；手机与电视之间也支持相关数据同步。同步效果受账号状态及服务端可用性影响。

## 更多实用功能

| 功能 | 说明 |
|---|---|
| 首页推荐 | 浏览推荐内容，发现正在热播的短剧 |
| 分类与剧场 | 按分类寻找感兴趣的作品 |
| 搜索 | 快速查找剧名与内容 |
| 排行榜 | 查看不同类型的热门榜单 |
| 剧集详情 | 查看作品信息、分集与相关内容 |
| 收藏与历史 | 保存喜欢的作品，接着上次进度观看 |
| 预约 | 关注尚未上线或即将更新的作品 |
| 消息中心 | 查看评论、点赞和提及等消息 |
| 离线缓存 | 管理下载任务与已缓存剧集 |
| MP4 合并 | 对符合条件的缓存分集进行合并管理 |

部分功能会因设备类型、账号状态、当前版本或相关服务接口情况而有所不同。

## 界面一览

### 电视端

<table>
<tr>
<td width="50%"><strong>首页 · 内容推荐</strong><br><img src="kotlin-tv/docs/首页.jpg" alt="红果TV电视端首页" width="100%"></td>
<td width="50%"><strong>剧场 · 分类浏览</strong><br><img src="kotlin-tv/docs/剧场.jpg" alt="红果TV电视端剧场" width="100%"></td>
</tr>
<tr>
<td><strong>排行榜 · 热门榜单</strong><br><img src="kotlin-tv/docs/排行榜.jpg" alt="红果TV电视端排行榜" width="100%"></td>
<td><strong>搜索 · 便捷查找</strong><br><img src="kotlin-tv/docs/搜索.jpg" alt="红果TV电视端搜索" width="100%"></td>
</tr>
<tr>
<td><strong>设置 · 个性化体验</strong><br><img src="kotlin-tv/docs/设置.jpg" alt="红果TV电视端设置" width="100%"></td>
<td><strong>投播 · 手机推送到电视</strong><br><img src="kotlin-tv/docs/投播.jpg" alt="红果TV电视端投播" width="100%"></td>
</tr>
</table>

## 下载与安装

### 正式版

<!-- OFFICIAL_RELEASE_INFO_START -->
- **当前版本：2.3.2**（versionCode：2026122401）
- **适用系统：Android 6.0 及以上**
- **安装包：约 7.3 MB**
- **包名：** `com.x.hongguotv`
- [下载正式版 APK](https://github.com/xycvip/AppDownload/releases/download/hongguotv-v2.3.2/HongguoTV-2.3.2.apk)
- [查看正式版 2.3.2 发布说明](https://github.com/xycvip/AppDownload/releases/tag/hongguotv-v2.3.2)
<!-- OFFICIAL_RELEASE_INFO_END -->

### 测试版

<!-- TEST_RELEASE_INFO_START -->
- **当前版本：0.0.161**（versionCode：161）
- **包名：** `com.x.hongguotv.bate`
- [下载测试版 APK](https://github.com/xycvip/HongGuoTV/releases/download/hongguotv-bate-v0.0.161/HongguoTV-0.0.161.apk)
- [查看测试版 0.0.161 发布说明](https://github.com/xycvip/HongGuoTV/releases/tag/hongguotv-bate-v0.0.161)
<!-- TEST_RELEASE_INFO_END -->

测试版用于提前体验和问题排查，功能或稳定性可能与正式版不同，可能出现异常。日常使用建议安装正式版。

**安装提示：** 如果系统提示无法安装，请先确认设备系统版本是否符合要求，以及设备上是否存在签名或包名不同的旧版本。正式版与测试版包名不同，可以并存安装。

## 项目与许可

红果TV 是由个人开发和维护的非官方客户端，与红果短剧及其运营主体不存在隶属、合作、代言或官方授权关系。

本项目以 **GPL-3.0** 许可证开源，详见 [LICENSE](LICENSE)。

项目参考与来源说明：

- 本项目派生自 [N3urda/hongguoTV](https://github.com/N3urda/hongguoTV)。
- 部分媒体处理与签名算法移植自 [woshishiq1/drpys](https://github.com/woshishiq1/drpys)。
- 手机端 UI 设计参考 [OOIUa/hongguo-android](https://github.com/OOIUa/hongguo-android)。

感谢相关项目作者的开源分享与设计启发。具体代码及其许可仍以各自项目的声明为准。

## 问题反馈

使用中遇到无法播放、页面异常、安装失败或数据同步问题，可以前往 [GitHub Issues](https://github.com/xycvip/HongGuoTV/issues) 反馈。

反馈时建议说明设备型号、Android 版本、应用版本和问题出现时的操作步骤。请勿公开提交账号密码、验证码等个人敏感信息。

## 免责声明

本项目仅供学习研究与个人技术交流。项目名称及文中涉及的第三方名称、商标，仅用于说明适配对象，不代表官方认可。

- **内容与权利：** 视频、图片、文字等内容的权利归各自权利人所有。本项目的开源许可证仅适用于相应代码，不授予第三方内容或服务的使用权。
- **合法使用：** 使用者应遵守适用法律法规、平台服务条款及权利人的授权要求。不得利用本项目绕过付费、访问权限或其他保护措施，也不得将其用于未经授权的下载、复制、传播或商业经营。
- **第三方服务：** 相关接口和服务由第三方提供，可能发生调整、限制或停止。本项目不保证其长期可用，也不保证账号、内容和数据服务始终正常。
- **使用风险：** 非官方客户端可能出现播放失败、数据同步异常或账号访问受限等情况，请在了解风险后自行决定是否使用。
- **权利反馈：** 如权利人认为项目存在侵权或不当使用，请通过 [Issue](https://github.com/xycvip/HongGuoTV/issues) 联系维护者，并提供必要的权属说明。核实后将及时处理。

---

<div align="center">

**红果TV · 把看短剧这件事，做得简单一点。**

</div>
