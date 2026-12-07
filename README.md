# ReelVault

<p align="center"><strong>海信 / 安卓电视上的海报墙影视客户端</strong></p>

<p align="center">基于 <a href="https://github.com/cx342662/CatTV">CatTV</a>（AVBox / TVBoxOS / FongMi 一脉）二次开发的 TV 分支，奈飞深色视觉（#141414 / #E50914）。</p>

---

## v0.1 版本说明

首个公开版本，聚焦电视端使用体验：

- **首页**：6 列 × 2 行海报墙，方向键跨行移动，点卡片直接进详情，无中间弹窗
- **多站聚合**：站点弹窗可多选（支持"只选 4K"、全选、设为主站），选中站点全部参与详情页聚合搜索
- **换源**：详情页换源行列出**全部已选站点**（含暂未收录该片的站点），4K 站优先；点任意站点即切站加载，或单独去该站检索同名片源
- **选集**：60 集级长剧集改为 8 列网格（编号 + 4K + 体积标签），选中红框、焦点白框
- **线路**：多线路切换（夸克原画 / UC原画 / 百度原画等），换站后自动刷新线路与选集
- 支持夸克 / UC / 百度等网盘线路（网盘类线路需在配置中心登录对应账号 Cookie）

包名：`com.reelvault.tv`　｜　版本：`0.1`（versionCode 68）　｜　构建类型：debug（可直接侧载）

## 构建

```bash
# 需要 JDK 21 + Android SDK
./gradlew :app:assembleDebug -PCATTV_TV_BUILD=true
# 产物：app/build/outputs/apk/debug/ReelVault_debug.apk
```

`-PCATTV_TV_BUILD=true` 切换 `app/src/tv/` 电视端源码集；不带该参数即为手机版。

## 安装

```bash
adb connect <电视IP>:5555
adb install -r ReelVault_debug.apk
```

## 说明

- 本软件**不预置、不内置**任何影视内容或订阅源，仅提供播放界面、源配置管理与本地播放能力；所有第三方源由用户自行添加，其合法性与可用性由用户自行判断。
- 播放历史、源配置等数据仅保存在本地设备。
- 本项目代码遵循上游 **AGPL-3.0** 许可；二次开发与分发须保留原始版权声明与出处。

## 致谢

- [AVBox](https://github.com/XiaochangXu/AVBox) — 原项目，感谢 [XiaochangXu](https://github.com/XiaochangXu)
- [CatTV](https://github.com/cx342662/CatTV) — TV 分支的直接上游
- [TVBoxOS](https://github.com/q215613905/TVBoxOS)、[FongMi/TV](https://github.com/FongMi/TV)
