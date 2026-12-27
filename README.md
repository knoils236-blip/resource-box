# PickBox（资源小盒子）

一个整理软件和素材资源的安卓 App，用 Kotlin 和 Jetpack Compose 写成，液态玻璃风格，支持浅色和深色。最低支持 Android 9。

## 功能

- 首页精选轮播、最新上架、分类浏览、搜索
- 资源详情：截图、安装教程和目录、下载渠道和提取码
- 评论区、用户之间的私信
- 收藏、历史记录、求资源、补链申请、举报
- 邮箱注册登录、改密码、注销账号
- 检查更新，在 App 里下载并安装新版本
- 适配手机和平板

## 说明

这个仓库只有 App 的用户端，不包含管理端和后端。直接编译只能看到欢迎页和登录页，登录和加载资源需要接上自己的后端。

所有请求都是 `POST` 到同一个地址，正文是 JSON：

```json
{ "fn": "接口名", "token": "登录令牌", "data": {} }
```

返回 `{ "code": 0, "data": {} }`，`code` 不为 0 时 `message` 是错误提示。用到的接口和参数见 [Api.kt](app/src/main/java/com/knoils/resourcebox/Api.kt) 和各页面里的 `Api.data(…)`、`Api.raw(…)`、`Api.auth(…)`。

## 编译

需要 JDK 17 和 Android SDK（compileSdk 36），设好 `JAVA_HOME` 和 `ANDROID_HOME`。

```bash
./gradlew assembleDebug -PapiUrl=https://你的后端地址/appApi
```

产物在 `app/build/outputs/apk/debug/`。也可以直接改 `app/build.gradle.kts` 里 `apiUrl` 的默认值。发布自己的版本前，还要改掉 `Data.kt` 里的联系邮箱 `CONTACT_EMAIL` 和检查更新用的仓库 `REPO`，以及 `Pages.kt` 里的隐私政策和用户协议。

跑测试：`./gradlew testDebugUnitTest`

## 许可

代码使用 [MIT](LICENSE) 许可。

字体 [Inter](https://github.com/rsms/inter) 版权归 The Inter Project Authors，使用 [SIL Open Font License 1.1](https://openfontlicense.org)，不在 MIT 许可范围内。
