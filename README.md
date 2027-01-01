# 键鼠直通（DirectInput）

独立 Android 应用（设计参考 Anland 的沉浸模式 `ImmersiveMode` / `InputGrab` / `jni/input_grab.c`）：
把物理键盘、鼠标**直接交给指定的应用**，支持在列表中自定义**多个**目标应用，
并提供 **Root** 与 **LSPosed** 两种能力。

## 功能

- 界面使用 **Miuix**（Compose Multiplatform 风格）重写，提供卡片式设置页、顶部栏、开关、单选、下拉框与对话框。
- 在应用内维护目标应用列表（可从已安装应用选择，也可手动输入包名），可添加多个。
- 通过无障碍服务监听前台应用切换：
  - 进入目标应用：自动接管物理键盘/鼠标；
  - 离开目标应用、切到其他应用、息屏或点击通知栏“停止”：立即归还输入。
- **Root 模式**（`libinputdirect.so`，参考 Anland `input_grab.c`）：
  - 在 root 上下文打开 `/dev/input/event*`，识别键盘和相对鼠标；
  - 对物理设备执行 `EVIOCGRAB` 独占抓取，使 Android 系统不再收到原始事件；
  - 通过 `/dev/uinput` 创建干净的虚拟键盘/鼠标，把抓取到的事件过滤后转发给 Android；
  - 可选过滤 `Home / Recents / Search` 等系统导航键，避免系统劫持按键；
  - **可选开启“键盘/鼠标 → 虚拟手柄（uinput）”开关**：改为创建标准虚拟手柄，适合原生支持手柄但不支持键鼠的游戏（如 Android 原神）；
  - 重连/热插拔：每 2 秒重新扫描，自动抓取新接入的蓝牙/无线键鼠；
  - 安全退出：stdin 心跳管道 EOF、6 秒无心跳、音量加+音量减应急组合、进程被杀（内核自动释放 grab）、通知栏停止；
  - 退出时主动发送按键/鼠标按钮释放事件，避免按键卡住。
- **虚拟手柄默认映射**（应用首页“键盘/鼠标 → 虚拟手柄（uinput）”开关）：
  - `W/A/S/D` → 左摇杆；鼠标移动 → 右摇杆（停止后 60ms 自动回中）
  - `Space` → A（跳跃/确认）
  - 鼠标左键 / `J` → X（普通攻击）
  - 鼠标右键 / `左Shift` → B（冲刺/闪避/取消）
  - `F` → Y（互动）
  - `E` → RB（元素战技）
  - `Q` → RT（元素爆发，同时输出 `BTN_TR2` 与 `ABS_RZ`）
  - `1 / 2 / 3 / 4` → 十字键 上/右/下/左（切换角色）
  - `Esc` → Start（暂停菜单），`Tab` → Select
  - 鼠标中键 → R3（元素视野）
  - 该开关可随时在应用内自由开关，切换后会立即重启当前目标应用上的输入会话。
- **自定义虚拟按键映射**（应用首页“编辑虚拟手柄按键映射”）：
  - 点击“添加映射” → 选择手柄动作（A/B/X/Y/LB/RB/LT/RT/Start/Select/L3/R3/十字键/左摇杆方向）
    → 选择物理输入类型：
    - “捕获键盘按键”：在弹窗中直接按下物理键盘按键（使用 evdev 扫描码）；
    - “选择鼠标按键”：左键/右键/中键/侧键1/侧键2；
  - 支持同一个输入映射多个手柄动作，也支持多个输入映射同一个动作；
  - 支持移除单条映射、清空映射、恢复默认映射；
  - 映射保存在应用偏好设置中，并同步发布到 `/data/adb/direct_input/mapping.conf`
    和 `/data/local/tmp/direct_input/mapping.conf`，root helper 通过 `--mapping` 读取；
  - 修改后返回目标应用会自动重启输入会话并应用新映射。
- **手柄 / 键盘模式切换**：
  - 首页“输入模式”单选：**手柄模式** / **键盘模式**；
  - 手柄模式：物理键鼠和屏幕虚拟按键输出虚拟手柄事件；
  - 键盘模式：物理键鼠直通，同时屏幕虚拟按键输出对应键盘/鼠标事件：
    - A→Space，B→Left Shift，X→鼠标左键，Y→F，LB→R，RB→E，LT→Left Ctrl，RT→Q，
      Start→Esc，Select→Tab，L3→C，R3→鼠标中键，
      十字键上/右/下/左→1/2/3/4；
    - 左侧屏幕摇杆超过死区后输出 WASD 按键；
    - 右侧“视角”屏幕摇杆持续输出鼠标相对移动 `REL_X/REL_Y`，用于转动视角。
- **屏幕虚拟手柄（无物理键盘时自动显示）**：
  - 首页开关“无物理键盘时显示屏幕虚拟手柄”，默认开启；
  - 需要授予“显示在其他应用上层”权限（首页“授权悬浮窗权限”）；
  - 当目标应用在前台且**没有检测到物理键盘**时，在屏幕上悬浮显示：
    - 左侧虚拟摇杆：移动（手柄模式输出左摇杆模拟量；键盘模式输出 WASD）；
    - 右侧“视角”虚拟摇杆：拖动控制视角/镜头（手柄模式输出右摇杆模拟量；键盘模式连续输出鼠标相对移动）；
    - 布局方案中的所有按键（默认含 A/B/X/Y、LB/RB/LT/RT、十字键、Start/Select/R3）；
  - 每个按钮都是独立的悬浮小窗口，未覆盖的区域仍可正常触摸游戏本身；
  - 物理键盘接入/拔出时通过 `InputManager` 自动隐藏/显示屏幕虚拟手柄；
  - 触控指令通过 root helper 的 stdin 行协议发送（`O <action> <0|1>` 和
    `S <lx> <ly> <rx> <ry>`），由 helper 写入虚拟手柄或虚拟键盘/鼠标 uinput 设备；
  - 即使没有连接任何物理键鼠，helper 也会保持运行（`READY 0`），仅由屏幕虚拟手柄驱动。
- **布局方案编辑与按应用选择方案**：
  - 首页“编辑屏幕按键布局方案”进入编辑器；
  - 可新建/重命名/删除/切换布局方案，设置默认方案；
  - 可添加/移除按键，编辑每个按键的：
    - 显示文字（支持两行，例如 `A\n跳`）；
    - 功能（手柄动作 A/B/X/Y/LB/RB/LT/RT/Start/Select/L3/R3/十字键/左摇杆方向）；
    - 位置（屏幕宽度 X%、高度 Y%，可拖动滑块调整）；
  - 在首页目标应用列表中点击“布局”可为单个目标应用指定专属布局方案，或跟随默认方案；
  - 布局保存在应用本地偏好设置中；进入目标应用时按“应用专属方案 → 默认方案”加载悬浮按键。
- **LSPosed 模式**（同一 APK 内，`xposed_init` 指向 `DirectInputHook`）：
  - 读取 `/data/adb/direct_input/config.json`（应用通过 Root 发布）；
  - Hook `system_server` 的 `PhoneWindowManager.interceptKeyBeforeQueueing` 与
    `interceptKeyBeforeDispatching`；
  - 当目标应用窗口获得焦点时：跳过系统对按键的消费，将按键直接放行给目标应用；
  - 电源键始终保留给 Android，作为安全兜底。
- LSPosed 检测：Hook 初始化后写 `/data/system/direct_input_lsp_alive`，应用通过 Root 读取并显示状态。

## 目录结构

```
DirectInput/
├── app/src/main/
│   ├── AndroidManifest.xml          # 普通应用 + LSPosed 模块（同一 APK）
│   ├── assets/xposed_init           # LSPosed 入口类
│   ├── java/com/anland/directinput/
│   │   ├── MainActivity.kt          # Miuix 配置界面：目标应用、开关、状态
│   │   ├── MappingActivity.kt       # Miuix 虚拟按键映射编辑界面
│   │   ├── LayoutEditorActivity.kt  # Miuix 屏幕按键布局方案编辑界面
│   │   ├── AboutActivity.kt         # Miuix 关于 / 声明页面
│   │   ├── MiuixUi.kt               # Miuix 主题与顶部栏公共组件
│   │   ├── Prefs.java               # 偏好设置 + 发布 config.json 给 LSPosed
│   │   ├── Su.java                  # 有界 root 命令执行
│   │   ├── RootInputSession.java    # 启动/心跳/停止 root helper
│   │   ├── DirectInputService.java  # 前台服务、通知栏、息屏释放
│   │   ├── DirectInputController.java # 前台应用 → 引擎切换协调
│   │   ├── ForegroundAccessibilityService.java # 前台应用监测
│   │   └── xposed/
│   │       ├── DirectInputHook.java # PhoneWindowManager hooks
│   │       ├── HookConfig.java      # 读取 /data/adb/direct_input/config.json
│   │       └── ForegroundResolver.java # 反射获取当前焦点窗口包名
│   ├── jni/
│   │   ├── input_direct.c           # Root helper: EVIOCGRAB + uinput
│   │   └── CMakeLists.txt
│   ├── res/xml/accessibility_service_config.xml
│   └── res/values/strings.xml
├── build.gradle / settings.gradle
└── gradlew
```

## 构建

需要 Android SDK（compileSdk 36）、NDK 和 JDK 17：

```bash
# 在仓库根目录执行；Release APK 需要签名，CI 中注入 debug keystore
./gradlew :app:assembleRelease
# APK: app/build/outputs/apk/release/app-release.apk
```

也可以通过 GitHub Actions 编译：`.github/workflows/build.yml` 会在推送代码或手动触发
`workflow_dispatch` 后自动构建 **Release** APK，并上传 artifact `DirectInput`
（`DirectInput-release.apk`）。推送 tag 时会创建 GitHub Release 并附加该 APK。

### 固定签名

每次 CI 构建都使用仓库 Secrets 中保存的**同一个 release keystore** 签名，保证后续版本
可以直接覆盖安装升级。需要在仓库 Settings → Secrets and variables → Actions 配置：

- `KEYSTORE_BASE64`：PKCS12/JKS keystore 的 Base64 内容；
- `KEYSTORE_PASSWORD`：keystore 密码；
- `KEY_ALIAS`：key alias；
- `KEY_PASSWORD`：key 密码。

工作流会解码 keystore 到临时目录，传入 Gradle 的 injected signing 参数签名，并在构建日志中
打印 `apksigner verify --print-certs` 的证书指纹以便核对。应用内“关于 DirectInput”页面
也会显示当前 APK 的版本、签名证书 SHA-256 指纹和开源地址。

`versionCode` 由 git 提交数量自动生成，`versionName` 带当前短提交哈希，保证每次构建版本号递增。

`app/build.gradle` 中：
- 使用 Kotlin 2.3.20 + Compose 编译器插件，并引入 `top.yukonga.miuix.kmp:miuix-android:0.8.8` 与 `miuix-icons-android:0.8.8` 作为界面库；
- `useLegacyPackaging = true` 让 Android 把 `libinputdirect.so` 解压为可执行文件，`su -c` 才能直接运行；
- `compileOnly 'de.robv.android.xposed:api:82'` 仅编译期引用 Xposed API。

## 使用

1. 安装 APK，打开“键鼠直通”。
2. 授予通知权限；点击“检测 Root”，在 Root 管理器（Magisk / KernelSU / APatch）中允许本应用。
3. 在系统设置中启用本应用的**无障碍服务**：
   `键鼠直通 · 前台应用监测`（用于识别前台应用）。
4. 关闭“键鼠直通”下方的总开关前，先在“目标应用”里添加需要直通键鼠的应用。
5. 若使用 LSPosed 增强：
   - 在 LSPosed 管理器中启用本模块（与应用是同一个 APK）；
   - 重启设备；
   - 打开应用，“LSPosed 模块”状态应显示“可用”。
6. 打开任一目标应用：
   - 通知栏显示“键鼠直通已开启”；
   - 物理键盘、鼠标被 `EVIOCGRAB` 抓取并通过虚拟设备转发给该应用；
   - 如启用了 LSPosed 增强，系统按键拦截被跳过，Home/Recents/音量等按键直接交给目标应用；
   - 如果目标游戏只支持手柄（例如 Android 原神），在首页打开“键盘/鼠标 → 虚拟手柄（uinput）”，
     应用会改用虚拟手柄输出；关闭该开关即恢复键盘/鼠标直通；
   - 需要调整键位时点击“编辑虚拟手柄按键映射”，添加或删除映射后返回目标应用即可生效；
   - 没有物理键盘时，授予悬浮窗权限后会自动显示屏幕虚拟手柄，直接点击/拖动屏幕按键操作，
     右侧“视角”摇杆拖动即可移动游戏视角；连接物理键盘后悬浮手柄自动隐藏。
7. 退出方式：
   - 切到其他应用 / 回到桌面（无障碍服务检测到前台变化）；
   - 同时按住 **音量加 + 音量减**；
   - 点击通知栏“停止”；
   - 息屏或关闭无障碍服务也会自动释放。

## Root 与 LSPosed 配置同步

应用每次修改开关/目标列表都会在后台通过 Root 写入：

```
/data/adb/direct_input/config.json
/data/local/tmp/direct_input/config.json（备用）
```

格式：

```json
{"version":1,"enabled":true,"root":true,"lsp":true,
 "blockSystemKeys":true,"targets":["com.example.game"]}
```

LSPosed Hook 每秒最多检查一次文件变化，读取失败/半写入时保留上一份有效配置，不会把系统进程搞崩。

## 软件声明 / 免责声明

本软件仅供个人学习、研究、调试及在合法拥有或获授权的设备上进行输入辅助使用。在包含反作弊系统、
行为检测、虚拟输入检测或类似机制的游戏及其他应用中使用本软件，可能违反目标应用的用户协议或
反作弊政策，并可能导致账号警告、限制、封禁、数据丢失等风险。

使用者应自行评估并承担使用本软件的全部风险与责任；开发者不对因使用、误用或无法使用本软件
导致的任何账号处罚、封禁、数据丢失、设备损坏、法律责任或其他直接/间接损失负责。
首次启动应用时会弹出声明，**同意按钮会强制倒计时 10 秒后才可点击**，用户必须阅读并点击
“我已阅读并同意”才能继续使用；不同意则退出。应用内首页“软件声明”按钮和“关于”页面
也可以随时查看完整声明内容。

## 说明与限制

- Root helper 启动时创建两个 uinput 设备：`DirectInput Virtual Keyboard` 和
  `DirectInput Virtual Mouse`；如果内核未开启 uinput 或 SELinux 拒绝 root 访问 `/dev/uinput`，
  helper 会输出 `ERROR uinput`，此时 Root 模式不可用（可改用 LSPosed 模式或检查 root 策略）。
- 为避免触摸手势冲突，当前只抓取键盘和相对鼠标，不抓触摸屏/触控板；可用 `--filter-system`
  过滤 Home / Recents / Search / Assistant 等系统键（默认在应用内开启）。
- LSPosed Hook 依赖 `com.android.server.policy.PhoneWindowManager` 类及
  `WindowManagerService.mCurrentFocus` 结构，AOSP 与大多数类原生 ROM 可用；
  深度定制 ROM（类名/字段不同）可能需要在 `ForegroundResolver` / `DirectInputHook` 中适配。
- 无障碍服务必须保持启用，否则无法自动感知目标应用切换；Root helper 本身仍受心跳、
  应急组合键、通知栏停止与进程退出自动释放保护。
- 安全提示：本应用会独占物理键盘/鼠标，请务必保留息屏、音量加+音量减和通知栏停止等退出路径。
