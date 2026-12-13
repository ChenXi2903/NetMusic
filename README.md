<h1><img src="icon.png" width="44" height="44" align="absmiddle" alt="NetMusic+"> NetMusic+</h1>

支持将 ncm、qmc、mp3、flac、mp4 带音频等格式文件导入本地播放器中播放的精简播放器。

Android 8.1 起（minSdk 27），零第三方依赖：全部界面自绘，播放走系统 `MediaPlayer` +
`MediaSession`，构建只用 aapt2 / javac / d8 / zipalign / apksigner，不需要 Gradle 和网络。

## 功能

- **三页**：播放 / 歌单 / 设置。播放页是旋转的黑胶唱片，圆心显示封面。
- **导入**：可从文件夹（SAF 目录授权或自带目录浏览器）、文件选择器，或「从音乐软件目录导入」
  （目前支持网易云音乐的下载目录）导入；导入在后台线程进行，进度显示在通知栏，不挡界面。
  视频文件自动抽取音轨，网易云 `.ncm` 自动解密成 flac/mp3 并把封面写进 FLAC 的 PICTURE 块 /
  mp3 的 APIC 帧；QQ 音乐 QMCv1 容器（`.qmc0/.qmc2/.qmc3/.qmc6/.qmcflac/.qmcogg`）可在本机解密。
- **歌单**：默认「已导入歌曲」是音频库，「红心歌单」是收藏；用户歌单最多 150 个。
  非库歌单内只存放 `xxxx.nmink` 指针文件，音频实体只保留一份在 `app_song_list`。
- **整理**：歌曲支持长按拖动排序、上移/下移、重命名（写回 ID3）、改作者、换封面、移入其他歌单。
- **分享**：歌曲菜单可直接把源文件丢进系统分享面板；歌单菜单会把整张歌单打成 zip 再分享。
- **播放**：单曲循环 / 列表循环 / 随机（一轮内不重复，播完整轮再重新洗牌，上一曲走真实播放历史）三种模式、定时关闭（含"结束后退出应用"）、
  下一曲插播、"添加到下一曲"优先于当前队列。
- **音频焦点**：独占播放时申请焦点，来电、语音助手等抢占会暂停且不自动续播；被其他应用
  压低音量时本应用音量同步压低（20%）而不是直接暂停；也可以整档关掉焦点。
- **输出路由**：拔出耳机 / 断开蓝牙后先确认输出是否落到扬声器，只在会外放时才暂停。
- **设置**：操作说明（可搜索）、自定义扩展名、权限与后台、音频焦点、输出路由、日志（可导出/删除）、
  存储位置（可迁到外置目录并还原）、配置导出与导入（zip 打包歌单+封面+设置）、关于与检查更新。

## 存储

默认所有数据都在应用私有目录，卸载即清理：

```
files/playlists/app_song_list/     音频实体
files/playlists/app_default_like/  红心指针
files/playlists/_歌单名_/          用户歌单指针（子目录为"歌曲簇"）
files/cache/                       元数据缓存、排序、用户自选的歌单封面
files/logs/                        基础日志 / 明细日志
```

歌曲封面不落盘：每次直接从音频容器里的 FLAC `PICTURE` 块或 ID3 `APIC` 帧读取，只在内存
`LruCache` 里留一份解码后的位图，退出即释放。只有"用户手动指定的歌单封面"会存成文件
（`files/cache/plcovers/`），因为那是用户数据而不是副本。

1.2 起，旧版本留在磁盘上的 `<歌名>.cover.jpg` / `<歌名>.cover.png` 副本会在启动扫描时被搬进
对应的音频文件（该文件还没有内嵌封面时），随后删除；`files/cache/covers/` 也会一并清空。

`.nmink` 是单行 JSON，`rel` 指向音频实体，其余字段是渲染快照：

```json
{"v":1,"rel":"app_song_list/x.flac","t":"标题","a":"作者","d":206586,"s":80416204,"m":1732800000000}
```

### 改到外置目录

设置 →「存储位置」可以把整个曲库（歌单 + 扫描数据库 + 排序 + 歌单封面）迁到
`<你选的目录>/NetMusic+/`，迁移完成后旧位置的数据会被删除；「还原到私有目录」可以迁回来。
该功能需要「所有文件访问权限」，没有权限时会先跳转授权页。

迁移流程是「复制 → 校验文件数与总字节 → 切换配置 → 删除旧副本」，校验不通过就整体回滚，
旧曲库保持不动。迁移期间进度显示在通知栏。

## 构建

需要 JDK 17 与 Android SDK（platform-tools 之外的 `platforms/android-34` 与
`build-tools/34.0.0`）。脚本从 `JAVA_HOME` / `ANDROID_SDK_ROOT` / `ANDROID_HOME` 找工具链，
找不到时回退到作者本机路径，改脚本顶部两行即可。

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\build.ps1
```

产物在 `build/NetMusic.apk`。默认用本地生成的 `keys/netmusic.jks` 签名；
想换签名就传入 Android 风格的 `keystore.properties`：

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\build.ps1 -KeystoreProps .\keystore.properties
```

`keys/` 与 `build/` 都在 `.gitignore` 里，**签名材料不要提交**。

### 播放状态容器（native）

随机不重复与「上一曲」的状态容器是 native 代码（`native-state/nmstate.c`），Java 侧只做调用：

- 源码 `native-state/nmstate.c`（容器逻辑 + JNI 入口）、`native-state/NativeState.java` 同目录的
  Java 声明在 `app/src/main/java/chenxi/netmusic/app/NativeState.java`；门面与 Java 回退分别是
  `PlayState.java` / `PlayStateJava.java`。`libnmstate.so` 缺失或调用失败时自动降级到 Java 实现，
  不会因为原生库问题中断播放。
- 预编译好的 `libnmstate.so` 已提交在 `app/src/main/jniLibs/{arm64-v8a,armeabi-v7a}/`；改 C 代码后
  用 NDK 重编（脚本 `native-state/build-libs.sh`，需把 `T` 指向本机 NDK 的 `toolchains/llvm/prebuilt/<host>/bin`），
  再把产物放回上面两个目录。
- 逻辑测试：`native-state/nmhost.c` 用 `gcc -O2 -o nmhost nmhost.c` 编译后直接跑（`./nmhost <可写目录>`），
  覆盖整轮不重复、上一曲回退、断电式重载、损坏文件拒读、重扫保留已播、两首歌边界。

## 版本

`version.txt` 是应用内「检查更新」读取的版本号（`raw.githubusercontent.com` 上的单行文本），
发新版时改这里再 release。

## 完整线（FULL）

同一套源码另有一个带软解后端的构建，用来播放 `MediaPlayer` 解不了的格式（ape、wv、wma 等）：

- 包名 `chenxi.netmusic.full`，展示名 `NetMusic+ FULL`，可与精简线同机共存、版本号与精简线一致；三个 provider 的 authority 跟着包名走（`chenxi.netmusic.full.logs` / `.exports` / `.share`），与精简线不冲突。
- 后端是 FFmpeg 7.1.1（只留音频解复用/解码/重采样，动态链接，**LGPL v2.1+**，不含 GPL 组件、
  不含 `libfdk_aac`、不含 `ffmpeg` 可执行文件），只在 `MediaPlayer` 打开失败或格式只由它支持时启用。
- 构建：`powershell -ExecutionPolicy Bypass -File .\build-full.ps1`，产物 `build-full/NetMusicFULL.apk`；
  原生库来自 `full-line/`（该目录与打包脚本不进主仓库，随 Release 以 zip 资产发布，内含
  LGPL 对应源码说明与复现步骤）。
## 已知限制

- QQ 音乐 QMCv1 容器（`qmc0/qmc2/qmc3/qmc6/qmcflac/qmcogg`）用固定表解密，已支持；
  QMCv2（`mflac/mgg/...`）与酷狗（`kgm/kgma/kgg/vpr`）、酷我（`kwm`）的密钥只能在运行中的
  桌面客户端里取到（Frida hook `QQMusicCommon.dll`、读 `KGMusicV3.db` 等），手机端无法复现，
  因此只做识别并提示"暂不支持"，不会写出解不开的坏文件。
- 汽水音乐本地缓存是 `.mdl`（MP4 容器 + CENC/AES-128-CTR），但解密所需的 `spade_a`
  存在宿主私有目录的 keva/缓存里，读取需要 root，普通安装无法实现，故未接入。
- 只在 Android 13 的真机上验证过界面与播放；更早的系统按其 API 分支实现，未逐一实机验证。
- 1.8 的音频焦点与拔出耳机处理只做了编译与代码级核对，没有在真机上逐场景验证
  （来电、导航播报、蓝牙断开、有线拔出各跑一遍），首次实机使用建议确认这四种情况的行为。
- QMCv1 解密路径按参考实现的算法逐行移植，但手头没有真实 `.qmc*` 样本，未做端到端实文件验证。

## 更新记录

### 1.8

主功能变更：接入音频焦点与输出路由处理，补齐播放器在系统层面的基本礼貌；收掉一批会吞错误、
会空转的代码。

> 已在 2026-12-06 发布为 [Release 1.8](https://github.com/ChenXi2903/NetMusic/releases/tag/v1.8)。

- 音频焦点分两档，设置页「音频焦点」里选：
  「独占」（默认）播放时申请焦点，来电、导航播报、其他播放器抢占就暂停；
  「不干预」完全不碰焦点，可以和其他应用同时出声。
- 被打断后**不自动续播**：短暂丢失（`AUDIOFOCUS_LOSS_TRANSIENT`）与彻底丢失都只暂停，
  恢复播放由用户决定；对方只要求压低音量（`AUDIOFOCUS_CAN_DUCK`）时把 `MediaPlayer`
  音量降到 20% 继续放。
- 焦点申请被拒（例如通话中）不再照旧 `start()`，而是停在暂停态并把状态同步到界面与通知。
- 输出路由分两档，设置页「拔出耳机 / 断开蓝牙」里选：
  「只在会外放时暂停」（默认）收到 `ACTION_AUDIO_BECOMING_NOISY` 后等 450 ms 查一次当前
  输出设备，只剩扬声器/听筒才暂停，切到蓝牙耳机等其他输出就继续放；
  「从不暂停」则完全不响应。
- 检查更新改为 5 秒硬超时（原来 8 秒），超时也会给结果，不再卡在"正在检查"。
- 稳定性：`Converter.extractAudio` 与全库扫描不再静默吞异常，转为日志；`FLAC` 元数据块、
  视频抽轨两个 `while (true)` 加了上界；新增进程级未捕获异常处理器，崩溃先落日志再交给系统。
- 拒绝 `.m4s`（fragmented MP4 分片）：播放器能打开但无法定位，导入时按内容识别后拒收。
- 不再把 wma / ape / wv / m4s 当可播放格式（系统解码器没有这三种），导入与扫描一并拒收，
  操作说明里的格式列表同步修正。
- `build.ps1` 删掉无效的 `--version-code / --version-name`（aapt2 只认 manifest）；
  构建脚本的重试只在 JVM 崩溃时生效，真正的编译错误立刻失败。
- 随机不重复与「上一曲」的播放状态改由 native 容器（`libnmstate.so`）管理：按歌曲 key 记录已播
  集合与轮次归档，跨轮次、跨重扫都不重复；上一曲按真实播放历史回退，不再依赖序号相邻。
  容器文件损坏、被截断或版本不符时整体拒读并从未播状态开始，不会把半截数据当成有效状态；
  原生库不可用时自动降级到 Java 实现。
- 修掉「已导入歌曲」删除语义的两处错误文案（操作说明与 1.7 的 Release 说明）：删歌是允许的，
  会删掉音频文件并从所有歌单移除。
- 顺带修掉分享面板里 6 个入口的标题乱码（`鍔犲叆姝屽崟` → `加入歌单`），这是 UTF-8
  被当成 GBK 解码后写回 manifest 留下的脏数据。

### 1.7

主功能变更：修数据安全问题与一批体验缺陷，无新增界面。

- 删歌仍然可以：在普通歌单里删只移除指针、音频保留；在「已导入歌曲」里删会删掉音频文件并从
  所有歌单一并消失，所以删除前会明确写出这一后果。
- 文件名形如「作曲者 作曲者2 - 歌名」（中横杠、左右各一个空格）时，标签读不出来就按
  「左边=作曲者，右边=歌名」显示；只认第一个 ` - `，`蔡健雅-红色高跟鞋` 这种不带空格的名称不拆。
- 重命名/改作者现在能写 FLAC：新增 `FlacTags` 重写 VORBIS_COMMENT，其他块与封面原样保留；
  写完同步内存里的标题，不会再出现"文件名改了但列表还显示旧名"。
- mp3 标签写入不再误吞 10 字节音频：只有 ID3v2.4 且真的带 footer 时才跳过 footer。
- 换封面保留透明通道：带 alpha 的图写成 PNG，不再被压成黑底 JPEG；FLAC 的 PNG 封面也能读到宽高。
- 存储迁移失败会回滚半份副本，不再让下一次迁移必然卡在校验失败。
- 导入、扫描、去重的开销降下来：指针刷新合并成 250 ms 一次；Migration 只在真的需要时跑；
  导入去重按文件长度建索引，不再每首扫全库；导入临时文件改成每次唯一的名字。
- 播放连续 3 首打不开就停下并提示，不再沿队列空转并把整库试一遍。
- 设置页「歌单上限」只统计自定义歌单（原来把两个内置歌单也算进去，显示成 N/152）。
- 歌单分享前先给出文件数与体积估计并确认。
- 不再每次启动重建空的 `cache/covers`（封面已内嵌在音频里）。

### 1.6

主功能变更：

- 新增「存储位置」设置项：曲库可迁到外置目录并还原，迁移带校验与通知栏进度。
- 新增分享：歌曲分享源文件、歌单分享为 zip。
- 导入/打包/迁移的进度改为通知栏后台进度，不再弹模态对话框挡界面。
- 歌单导入新增「从音乐软件目录导入」，首选网易云音乐的下载目录。
- 解密接入 QMCv1（无密钥那批），其余需桌面端密钥的容器明确提示不支持。
- README 增加更新记录，此后每次改源码都写清变更与主功能变化。

### 1.5

- 播放控件托盘两个按钮统一为 52dp 方框，修复"上一曲偏小"。
- 播放三角水平居中（`ic_play` 包围盒改为 6.5–17.5）。
- 删空歌单后重新导入时，`Pl` 队列会按当前歌单重建，上下曲不再失效。
