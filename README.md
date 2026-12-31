# Jeyboard 1.2.3

J 的安卓原生键盘：打中文拼音，待选栏里每个候选词上面是英文、下面是中文，
边打字边学英语。三要素（流畅、简洁、高级）+ 120 帧 + 主题随系统改变。

## 功能

- 26 键拼音输入，候选词两行显示（英文小字在上、中文大字在下），每个候选都有英文，
  候选之间竖线分隔；点候选上屏中文，**长按候选直接上屏英文**
- 预输入拼音只显示在键盘内（分音节，如 ni hao），不进对话框；候选栏右边 ∨ 展开全部候选
- 连打一串拼音智能分词（woaixuexiyingyu → 我爱学习英语），不再出现「没有候选词」；
  中文模式左下角为分词键「'词」手动断词；简拼支持更长（bhys → 不好意思、
  wsm → 为什么），也支持全拼+简拼混打（nih → 你好，zhonggr → 中国人）
- 中/英切换；英文模式有单词补全候选（中文意思在上、英文在下按难度五色，
  点选上屏英文+空格，长按上屏中文意思，空格上屏原样输入并学习）；
  英文大写键为向上宽 V，双击锁定大写（图标下加一横）；中文标点
- 按键视觉反馈：按下高亮（动态颜色+强调描边），字母键上方弹出放大预览气泡，
  候选点按也有高亮；无声音、无震动
- 候选中文永不省略（按实测文字宽度定宽），第一个候选两行都不省略；
  英文释义先缩字号再省略（上限 24 字符）
- 错误改正：打错、少打、多打一个字母也能出候选（nihap/niihao/jianpn → 你好/键盘），
  模糊音（souji → 手机）；英文按难度五色显示：绿（简单）蓝紫橙红（难），
  太长的英文自动省略，不占候选区
- 数字键默认 9 键键盘，可切换为符号页并记住选择（设置里也能改）
- 顶部工具栏纯图标：最左应用图标（点开键盘内设置，M 陪打字），中间平分常用语/剪贴板
  图标，最右 ∨ 收起键盘；输入时候选栏覆盖工具栏
- 常用语：默认空着，在键盘内添加/编辑/删除（不跳应用），点按一键发送
- 剪贴板：键盘内查看，最近 20 条，点按粘贴，可置顶、删除、清空、存为常用语
- 智能词库记忆：选词频率、上次选择置顶、前后词搭配（bigram）、反复连打的词组
  自动学成新词（如你好+吗 → 你好吗，可用 nhm 打出）；设置里可清除学习记录
- 颜色为谷歌键盘式动态取色（Material You），跟随系统深浅色；按键无声音、无震动
- 键盘底部留出系统快速切换键的位置，不与 123/回车键重合
- 备份与恢复：主应用里可把常用语+剪贴板+学习记录导出为 JSON 文件（系统文件选择器，
  无需权限），重装/换机后导入恢复（合并导入，不覆盖已有）
- 全离线，**没有任何权限**（无联网权限），所有数据只存在手机本地

## 启用方法

1. 安装 APK，打开 Jeyboard
2. 点「① 启用键盘」，在系统列表里打开 Jeyboard 开关（系统提醒点「确定」）
3. 点「② 切换到 Jeyboard」，选中它
4. 在应用里的「试一试」输入框打拼音验证

## 词库

共 **108,578 条**（单字 8,889 / 双字 57,083 / 三字 20,222 / 四字 17,953 / 更长 4,431），
文件 `app/src/main/assets/dict.tsv`，按拼音排序，列为
`拼音 \t 简拼 \t 中文 \t 英文释义 \t 词频`。

数据来源与许可：

- 中文词、拼音、英文释义：[CC-CEDICT](https://cc-cedict.org/)，CC BY-SA 4.0
- 词频排序：[jieba](https://github.com/fxsjy/jieba) 词典，MIT
- 约 400 个最常用词的英文释义做了人工校订（如 你好=hello、学习=study），
  见 `tools/build_dict.py` 的 OVERRIDES

英文词库 `app/src/main/assets/english.tsv` 共 **51,125 词**（43,995 带中文意思），
来源：FrequencyWords en_50k 词频、google-10000-english 20k 词频、
ECDICT 英汉翻译、Jtudy 四六级词表与 dict.tsv 反向映射；
重建：`python3 tools/build_english.py`，验证：`python3 tools/verify_v121.py`。

重建中文词库：下载 CC-CEDICT 与 jieba dict.txt 到 `/tmp/jeydict/` 后运行
`python3 tools/build_dict.py`；候选质量验证：`python3 tools/verify_lookup.py`
（与应用内 `Dict.kt` 相同的查找算法，含学习模拟）。
图标：M 半身像左手抓 J、右手抓 M（深粉粗体大字母，白+深色描边），
`python3 tools/make_icon_v121.py`。

## 构建

离线工具链在 `~/workspace/.android-tools`（JDK、SDK、Gradle 8.9、本地 Maven 仓库）。
在工程目录运行（注意 IPv4 参数，本机 Gradle daemon 需要）：

```bash
JAVA_HOME=~/workspace/.android-tools/jdk \
ANDROID_HOME=~/workspace/.android-tools/sdk \
ANDROID_SDK_ROOT=~/workspace/.android-tools/sdk \
GRADLE_USER_HOME=~/workspace/.android-tools/gradle-home \
GRADLE_OPTS='-Djava.net.preferIPv4Stack=true' \
~/workspace/.android-tools/gradle-8.9/bin/gradle --offline \
  -Djava.net.preferIPv4Stack=true \
  -I ~/workspace/.android-tools/local-repo.init.gradle.kts assembleDebug
```

applicationId `com.jeyboard.app`（保持不变）。签名使用工程外
`~/workspace/.signing/` 的固定钥匙（`signing.properties` 指向 keystore，
不在源码包内）：每个版本证书相同，可直接覆盖安装、保留数据。
若该目录不存在（如从源码包构建），自动回退默认 debug 签名，仍可构建。
注意：1.1.2 是换固定签名后交付的第一版（同时修复 1.1.0 键盘服务启动崩溃），
从 1.1.0 及更早版本升级需先卸载旧版（仅此一次），之后所有版本覆盖安装。
纯原生 Views、无第三方依赖；IME 服务为 `JeyboardService`，
词库查找为 `Dict.kt`，本地数据（常用语/剪贴板/学习记录）为 `Store.kt`。

## 已知限制

- 候选排序是词频 + 个人习惯，没有整句语言模型，长串拼音需要逐词选
- 剪贴板：连着复制多条、中间没打开键盘时，可能只保留最后一条（安卓系统限制）
- 120 帧为「请求最高刷新率模式」，实际帧率取决于手机屏幕与系统调度


> 注：图标图片、Gradle wrapper jar 等二进制文件暂未同步到本仓库，文字源码完整；补齐二进制文件后可直接构建。签名钥匙不在仓库中，本地构建时会回退到 debug 签名。
