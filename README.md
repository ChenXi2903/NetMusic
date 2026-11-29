<h1><img src="icon.png" width="44" height="44" align="absmiddle" alt="NetMusic+"> NetMusic+</h1>

支持将 ncm、mp3、mp4 带音频等格式文件导入本地播放器中播放的精简播放器。

Android 8.1 起（minSdk 27），零第三方依赖：全部界面自绘，播放走系统 `MediaPlayer` +
`MediaSession`，构建只用 aapt2 / javac / d8 / zipalign / apksigner，不需要 Gradle 和网络。

## 功能

- **三页**：播放 / 歌单 / 设置。播放页是旋转的黑胶唱片，圆心显示封面。
- **导入**：可从文件夹（SAF 目录授权或自带目录浏览器）或文件选择器导入；导入逐首生效，带进度。
  视频文件自动抽取音轨，网易云 `.ncm` 自动解密成 flac/mp3 并把封面写进 FLAC 的 PICTURE 块 / mp3 的 APIC 帧。
- **歌单**：默认「已导入歌曲」是音频库，「红心歌单」是收藏；用户歌单最多 150 个。
  非库歌单内只存放 `xxxx.nmink` 指针文件，音频实体只保留一份在 `app_song_list`。
- **整理**：歌曲支持长按拖动排序、上移/下移、重命名（写回 ID3）、改作者、换封面、移入其他歌单。
- **播放**：单曲循环 / 列表循环 / 随机三种模式、定时关闭（含"结束后退出应用"）、
  下一曲插播、"添加到下一曲"优先于当前队列。
- **设置**：操作说明（可搜索）、自定义扩展名、权限与后台、日志（可导出/删除）、
  配置导出与导入（zip 打包歌单+封面+设置）、关于与检查更新。

## 存储

所有数据都在应用私有目录，卸载即清理：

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

## 版本

`version.txt` 是应用内「检查更新」读取的版本号（`raw.githubusercontent.com` 上的单行文本），
发新版时改这里再 release。

## 已知限制

- QQ 音乐私有格式（qmc*/mflac/mgg）不做支持：其流密码未公开，用错密钥会产出能播放的噪音，
  因此宁可跳过文件也不写坏文件。
- 只在 Android 13 的真机上验证过界面与播放；更早的系统按其 API 分支实现，未逐一实机验证。
