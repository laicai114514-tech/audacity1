# AudioLab — Android 多轨音频编辑器（Kotlin + Jetpack Compose）

原生的、类 Audacity 的多轨音频编辑器。不是 Audacity 源码的移植，代码全部为本项目原创。

## 界面
固定横屏（支持左右两个横屏方向）。左侧：状态栏 → 时间标尺 → 轨道列表（每条轨道左边是控制头：名称 / 静音 / 独奏 / 设置，右边是波形）→ 滚动条 → 播放·录音·撤销·缩放控制。右侧：文件 / 轨道 / 编辑 / 效果 按钮面板。

## 多轨
- 每次「导入」或「录音」都会新建一条轨道；点轨道的波形或控制头即可选中它（高亮）。
- 每条轨道：静音、独奏（独奏优先于静音）、音量（-60 ~ +24 dB）、声像（左 ~ 右）、改名、复制、删除。轨道设置里的音量 / 声像在播放中实时生效。
- 所有轨道共用采样率：第一条轨道决定工程采样率，之后导入的会自动重采样到该采样率。
- 编辑目标：默认只改选中的轨道；打开「编辑全部轨道」后，删除 / 剪切 / 裁剪 / 静音 / 所有效果会同时作用于每一条轨道。
- 混缩：把所有未静音的轨道混成一条新的立体声轨（原轨道保留）。导出时自动混音（混音有削波会提示）。
- 录音：录进一条新轨道，从光标处开始；打开「录音时播放其他轨」可边听边录（没有延迟补偿，录完如有错位可用「生成 → 静音」补位）。
- 撤销 / 重做是整个工程级别的，并且共享未改动的轨道数据，占内存很小。

## 效果（右侧「效果…」「生成…」）
有选区只处理选区，没有选区处理整条轨道（或开启“编辑全部轨道”后处理所有轨道）。
- 音量与淡化：音量（放大/减小）、标准化、淡入、淡出、反转、反相
- 滤波与均衡：低通、高通（24 dB/oct）、低音/高音、五段均衡器（100 Hz / 400 Hz / 1 kHz / 4 kHz / 10 kHz）
- 动态：压缩器（阈值、压缩比、启动、释放、补偿增益）、限幅器、失真
- 回声与混响：回声（延迟、衰减）、混响（房间大小、阻尼、混响比例）
- 速度与音调：变速（同时变调）、变速不变调（WSOLA）、变调不变速（-12 ~ +12 半音）
- 降噪与清理：降噪（先选一段纯噪声点「第 1 步：获取噪声样本」，再点「第 2 步：应用降噪」，基于频谱减法）、截断静音
- 生成：静音、音调（正弦 / 方波 / 锯齿 / 白噪声）

## 其它功能
- 导入：mp3 / m4a·aac / ogg / flac / wav / opus / amr 等（凡是系统 MediaCodec 能解码的格式）；也可从文件管理器“用本应用打开”或“分享”音频过来
- 波形：双声道分轨显示；放大 / 缩小 / 适应 / 缩放到选区 / 滑块滚动
- 选择：拖动选区、点按设置光标、全选；剪切 / 复制 / 粘贴 / 删除 / 裁剪 / 静音
- 导出：WAV（16 位无损）、M4A（AAC 192 kbps）；有选区时只导出选区

## 在 GitHub 上编译（推荐，不用装 Android Studio）
仓库里已经带好了 GitHub Actions 工作流（`.github/workflows/build.yml`），推送后云端自动编译出 APK。

1. 新建一个 GitHub 仓库（私有也行），把本压缩包解压后的**所有文件**放到仓库根目录，注意包括隐藏文件夹 `.github`
   （网页拖拽上传有时会漏掉隐藏文件夹，用 `git add . && git commit && git push` 最稳）。
2. 推送后打开仓库的 **Actions** 页签，会看到名为 **Build APK** 的运行（也可以在这里点 *Run workflow* 手动触发）。
3. 大约 5～10 分钟后完成。进入这次运行的页面，拉到底部 **Artifacts**，下载 `AudioLab-debug-apk`，解压得到 `app-debug.apk`，装到手机即可
   （debug 签名，系统可能提示“未知来源”，允许即可）。
4. 想要一个固定的下载链接：给仓库打一个以 `v` 开头的标签，例如 `git tag v0.1.0 && git push origin v0.1.0`，
   工作流会把 APK 发布到仓库的 **Releases** 页面。
5. 如果编译失败：点开失败的运行，展开红色的 **Build** 步骤就能看到报错；也可以下载 Artifacts 里的 `build-log`。把报错贴给我即可。

工作流里还有一个 `core-tests` 任务：在云端编译并运行 `tests/CoreTest.kt`（91 项核心逻辑检查），和 APK 编译互不影响。

## 本地构建（可选）
需要 JDK 17+、Android SDK 34。用 Android Studio 打开本文件夹，等 Gradle Sync 完成后点 Run；
或命令行 `./gradlew assembleDebug`，APK 在 `app/build/outputs/apk/debug/app-debug.apk`。

## 已知限制
- 轨道都从 0 秒开始，没有“拖动片段改变起点”：要错开位置，用「生成 → 静音」在前面补空白，或在光标处粘贴。
- 没有插件（VST / LV2 / Nyquist 等桌面插件在 Android 上无法加载），效果全部是内置算法；没有频谱视图、自动闪避、相位器 / 哇音等。
- 没有工程文件（.aup3）：编辑结果请导出保存；应用被系统杀掉后未导出的内容会丢失。
- 不支持 MP3 导出（Android 没有自带 MP3 编码器），请用 M4A 或 WAV。
- 效果和混音在 16 位范围内处理，增益过大会硬削波（导出 / 混缩时会提示削波数量）。
- 超过 2 声道的文件只取前两个声道；采样率不同的轨道用线性重采样（无抗混叠滤波）。
- 暂无双指缩放，请用缩放按钮；播放 / 录音使用设备默认输出 / 输入。
- 变速不变调、变调不变速、降噪都是计算密集型：很长的音频会处理几秒到几十秒（界面会显示进度条）。

## 代码结构
```
app/src/main/java/com/hmclash/audiolab/
  core/    纯 Kotlin（不依赖 Android）：Pcm、Project / Track / Mixer、编辑、效果目录 Effects、
           DSP（滤波器 / 压缩 / 混响 / WSOLA / STFT 降噪）、波形峰值缓存、WAV、撤销历史
  audio/   Decoder（MediaCodec 解码）、Player（AudioTrack，实时混音）、Recorder（AudioRecord）、Exporter（WAV / M4A）
  ui/      EditorViewModel、TrackViews（标尺 / 轨道波形 / 控制头）、Dialogs（轨道设置 / 效果列表 / 参数滑块）、MainScreen、Theme
tests/CoreTest.kt   core 的 JVM 测试（91 项检查）
```

## 运行 core 测试（不需要 Android）
```
kotlinc app/src/main/java/com/hmclash/audiolab/core/*.kt tests/CoreTest.kt -include-runtime -d core-test.jar
java -jar core-test.jar
```
