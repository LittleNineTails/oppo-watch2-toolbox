# AOD 渲染修复记录（2026-10-20 ~ 10-21）

> 安装版本：**478 / 6.19.148**（versionCode 425 → 478）
> 基准表盘：**healthscale（健康刻度）** —— 逐元素与官方对齐，作为回归参照
> 所有修复均为**通用规则**，不含任何逐盘写死的数字

---

## 一、修好的 bug（13 条，按发现顺序）

### 1. fmt=6 颜色解码错误（红蓝互换）
- **现象**：周几环里出现青色实心圆
- **根因**：`fmt=6` 被当成 ARGB4444 / ABGR4444 解，实际是 **RGBA4444（R 在 HIGH nibble、A 在 LOW nibble）**
- **证据**：101×100 白字环块，A=hi → 47.3% 不透明、黄色(254,254,117) ✗；RGB high/A low → 27.6% 不透明、白色(193,193,193) ✓ 与官方一致
- **通用性**：所有表盘的 fmt=6 图像块

### 2. 层级错误（环压住指针）
- **根因**：绘制顺序
- **修法**：三遍 —— 底图/数字/文本 → 模块层 → 指针
- **依据**：引擎 `c.d.a.b.a.c.a(Canvas)` 的调用顺序

### 3. 降白只变一半
- **现象**：拖亮度滑块，只有电量环/周几环/数字/日期变暗，STEPS/KCAL 的圆环和指针不变
- **根因**：降白按**层白名单**逐层乘系数，漏掉的层不压
- **修法**：改成**整块画布一次性压**（画完盖一张 alpha=(255-系数) 的纯黑矩形，等价整幅 MULTIPLY）
- **通用性**：所有表盘、所有层

### 4. AOD 不吃降白设置
- **现象**：设置页预览会变，AOD 悬浮窗不动
- **根因**：`subDim` 只在拖滑块那一刻刷新，**之后创建的实例永远保持初值 255**
- **证据**：`subDim=255 (100%)` 同时 `pref=60`
- **修法**：`onAttachedToWindow` 里读一次偏好（覆盖 AOD 悬浮窗 / AodScreenActivity / 设置页预览三条路）

### 5. 环被画两次 ⇒ 比原厂亮
- **根因**：style0 的 type-3 已画过周几环/电量环，模块层又把**同一张半透明白精灵**（alpha 17~34）贴了第二遍 ⇒ alpha 叠加
- **证据**：`drawMods called: viewMods=2 planMods=2`，同一 101×100 图、同一 (240,188)
- **修法**：模块盒子与 style0 已产出的 IMG 盒子重合（±3px）⇒ 跳过
- **效果**：平均亮度 42.1 → **31.7**；官方 30.7

### 6. 数字字形不对（字体没加载）
- **现象**：日期/电量数字比官方粗
- **根因**：`load()` 的 style0 分支在 :348 提前 return，**永远走不到 `tfNum = loadFont(...)`**
- **证据**：磁盘上 `font_num.ttf` 存在，但 `tfNum=false`
- **修法**：在 `loadPlanModsOnly()` 里加载字体（style0 路径必经之处）
- **通用性**：**28/35 张盘带 `OPPOWatchfaceSans*`**
- **效果**：平均亮度 30.7 == 官方 30.7

### 7. 星期高亮差一天
- **现象**：今天周二，红色高亮却在 MON
- **根因**：`week_<i>` 第 0 帧 = **周日**（模块路径 `i = DAY_OF_WEEK - 1` 一直是对的），
  而 style0 那条按「周一=0」算（`k = weekday - 1`）
- **修法**：`k = weekday % 7` ⇒ MON(1)→1 … SAT(6)→6、SUN(7)→0

### 8. 小表盘装饰针没画
- **根因**：`hand()` 的 switch 只认 att 1/9/13，89/91 进 default 被跳过
- **修法**：89/91 按固定角度 0°（正上方）画
- **通用性**：语料实测 **6/28 张盘**含 89/91（healthcodeblack / healthscale / minimalscaleblack / rhythmscaleblack / speedmaster / vibrantmeterorange）

### 9. 小表盘指针锚点差 1px（逐次收敛，用户目视定稿）
- **收敛过程**：dy=0 ⇒ 偏上；dy=+2 ⇒ 偏下；**dy=+1 ⇒ 严丝合缝**
- **教训**：红色秒针斜穿取样框，**包围盒/重心测量全部被污染**，量与目视四次全部相反
- **⇒ 以后调 1~2px 锚点以肉眼确认为准**

### 10. 日期行「10月20日」画在左下角
- **根因**：type-5 的 att=18 是**占位盒**（area=(0,−1) w=h=1），真位置在引擎 dimen（290,250）
- **修法**：type-5 的 att=18 **不画**；type-13 的 att=18 **照画**（它有真实 y）
- **依据**：`healthscale` 官方**没有**这行文字（日期是画在周几环圈内的数字）；`officialbignumbers` 有

### 11. 日期数字（周几环圈心的 20）不显示
- **根因**：三个守卫（`batPx<=0`/`batX<0`/`battery<0`）把日期一起挡掉
- **修法**：日期与电量**独立判断**；位置用 plan 的 `date_x/date_y`（`healthscale` = 290/250，与引擎 `:327` 一致）

### 12. ★ 数字组 slot 错位（"时间不对"的真因）
- **现象**：00:26 显示 0020；01:00 显示 0101 里的分个位是小时个位
- **根因**：`slotOf()` **形状优先**。cand 按 (y,x) 排 ⇒ 实际顺序 rec1,rec0,rec3,rec2；
  形状序列 want={3,10,6,10,6,10} 走到 rec3 时 count=10 正好等于 want[1]=10 ⇒ 判成"时个位"
  ⇒ **两个 count=10 的组（时个位/分个位）必然混淆**
- **证据**：`digits rec=3 att=11 count=10 slot=1 v=1`（应为 slot=3）
- **修法**：**att 明确时优先信 att**（2/3/10/11 → 0/1/2/3），形状匹配降级为兜底
- **通用性**：所有数字表盘

### 13. 无秒针表盘永不重绘（"时间冻住"）
- **现象**：00:20 画出的 0020 一直停到 00:39
- **根因**：重绘条件 `if (down && (secondHand || nSecond > 0))` 对无秒针表盘**恒为 false** ⇒ 永不排下一次
- **修法**：把排程提到 `onDraw` 最外层 `finally`；无秒针时 `postNextMinute()`（下个整分钟 +80ms）
- **证据**：`onDraw #3 now=00:41:00.012` / `#5 now=00:42:00.037`
- **通用性**：**所有无秒针表盘**

---

## 二、引擎声明的几何怎么取（今天确立的通用做法）

```
表盘 APK 的引擎 smali
   → 找 ResourcesUtil.getDimension / getRect 的实参
   → R$dimen id → aapt2 反查名字 → 取 476x402 桶里的 px
   → 写进 plan.txt（dtext_* / stext_* / txt*_*）
   → 渲染端按 plan 画
```

**实例（activity 每日活动，全部有 class:line 证据）：**
| 元素 | dimen | 值 |
|---|---|---|
| 四位锚点 | daily_activities_high_hour_x / low_hour_x / high_minute_x / low_minute_x | 136 / 170 / 232 / 266 |
| 基线 | daily_activities_time_y | 411 |
| 字号 | daily_activities_time_text_size | 53 |
| 冒号 | daily_activities_colon_x / colon_y | 201 / 411 |

**officialbignumbers 的日期字号 = `R$dimen.testsizess` = 28 px**
（`OfficialBignumbersWatchFaceEngine:200`；我们通用公式给 23 ✗ —— **待修**）

---

## 三、同一个坑害了 5 次（关键教训）

```
load() 的 style0 分支在 :348 提前 return，绕过了后面的初始化
  ⇒ 字体没加载 (6)
  ⇒ 画笔对齐没设 (电量数字 / -- / 四位数，共 3 次)
  ⇒ 建帧标志没传 (两个时间)
⇒ 以后凡是"两路都得有"的初始化，必须放在两路的必经点，或者显式传参
```

**另外两条同类教训：**
- **静态字段在多实例下会串味**（预览盒 + AOD 悬浮窗）⇒ 用参数传
- **同一个值有两个调用点时，只改一处等于没改**（`build()` 两个调用点）

---

## 四、已知缺口（不是 bug，是硬边界）

| 缺口 | 原因 |
|---|---|
| STEPS / KCAL 数值恒为 `--` | HealthProvider 内部签名校验，探针 47/47 全部 `SecurityException: signature not match` |
| STEP_COUNTER 首值缺失 | 传感器是 ON_CHANGE，不动就不推值 |
| 「每日活动」日期行缺失 | 引擎那段 drawText 还没接到 plan |
| 「神秘大数字」日期字号偏小 | 公式 23 vs 官方 28（dimen `testsizess`）|
| 8 张盘的引擎元素层 | 它们的布局不在 `R.dimen`（立即数/现算/RectF），ROWS 为空 |

---

## 五、怎么验证（回归清单）

以 **healthscale** 为基准，逐项对照官方表盘：

```
□ 数字 12/10/2/8/4/6 位置字重
□ STEPS / KCAL 小表盘：环、刻度、两根红针（位置、长度、枢轴）
□ 电量环 + 闪电 + 数字（居中）
□ 周几环：红字 = 今天、圈心数字 = 当月日期
□ 三支指针角度 = 当前时间（12 小时盘）
□ 平均亮度 ≈ 官方（30.7）
□ 拖「亮度上限」滑块：整张盘一起变，不残留
□ 无秒针盘：每分钟准时跳
```

---

## 六、回滚

- 无 git，回滚点：`snapshots\OS-snapshot-*.zip`
- 逐版 APK 在 `NativeSettingsOpener\dist\`（425 → 478 都在）
- **基准可用版本：461**（healthscale 结构/字体/降白/指针全部对齐）
---

# 补记（第二轮：6.19.129 → 6.19.171 / 459 → 501）

## 七、又修掉的 9 条

### 14. 无秒针表盘永不重绘（"时间冻住"）
- **现象**：00:20 画的 `0020` 停到 00:39 不动
- **根因**：`if (down && (secondHand || nSecond > 0)) postInvalidateDelayed(1000);`
  对无秒针表盘**恒 false** ⇒ 永不排下一次重绘
- **修法**：排程提到 `onDraw` 最外层 `finally`；无秒针时 `postNextMinute()`（下个整分钟 +80ms）
- **证据**：`onDraw #3 now=00:41:00.012` / `#5 now=00:42:00.037`
- **通用性**：所有无秒针表盘

### 15. ★ 数字组 slot 错位（"时间显示不对"的真因）
- **现象**：分个位显示的是**小时个位**
- **根因**：`slotOf()` **形状优先**。cand 按 (y,x) 排 ⇒ rec1,rec0,rec3,rec2；
  形状序列 `{3,10,6,10,6,10}` 走到 rec3 时 count=10 正好等于 want[1]=10 ⇒ 判成"时个位"
- **证据**：`digits rec=3 att=11 count=10 slot=1 v=1`（应 slot=3）
- **修法**：**att 优先**（2/3/10/11 → 0/1/2/3），形状匹配降级为兜底
- **通用性**：所有数字表盘

### 16. style0 跳过兜底、却没人接手时间层
- **根因**：plan 声明了时间层 ⇒ style0 不补 42% 兜底 ✓，但 plan 的 `drawDeclaredTime` 在
  style0 路径里**永远不执行**（`onDraw` 提前 return）⇒ 这一层谁都不画
- **修法**：在 `midLayer` 里补 `drawDeclaredTime` + `drawDateRow`

### 17. 时间层没设居中对齐（整体右移半个字宽）
- **根因**：`drawDeclaredTime` 没设 `Align.CENTER`（style0 路径 `load()` 提前 return，
  那段初始化没执行），x=136/170/232/266 被当左边缘
- **修法**：方法内显式设 `Align.CENTER`（**第 3 次踩同一个坑**）

### 18. 两个时间同时出现
- **根因 ①**：`engineTimeDeclared` 用了**静态字段**，设置页预览盒与 AOD 悬浮窗
  两个 `FaceView` 实例互相覆盖 ⇒ 有时两边都画
- **根因 ②**：`loadStyle()` 建帧时用的是 2 参 `build()`（engineTime 恒 false），
  且它同时写了 `styleStamp` ⇒ 首帧不重建 ⇒ 用的就是"带兜底"那一帧
- **修法**：改成**参数**一路传（`build(l,d,engineTime)` → `fallbackClock(...)`）；`loadStyle` 也传

### 19. ★ 日期行字体：**系统族名 vs 资产文件**
- **根因**：引擎 `initDatePaint()` 用的是 `Typeface.create("sys-sans-en")`（**系统族名**），
  我们却按"盘里有 `OPPOSans_Design2.07_No.ttf`"去加载资产 ⇒ 字宽差 7px，
  当时靠 -0.036em 负字距"凑"回来（掩盖而非修复）
- **修法**：字体表支持族名（`family:xxx`），`copyFont` 对无扩展名的声明直接登记名字
- **效果**：换成同族字体后**字距补偿归零**，宽度 172 vs 官方 173 ✓
- **这是「每个字体都有细微偏移」的真正主因**

### 20. 基线算法用错字段
- **根因**：我们用 `(ascent+descent)/2`，官方 `TextUtil.getTextBaseLine` 用
  `centerY - top/2 - bottom/2`（**top/bottom**，不是 ascent/descent）⇒ 差 1~2px
- **修法**：逐字复刻；再加全局 `DATE_CY_NUDGE = -1.0`（0 ⇒ 低1.5px，-1.5 ⇒ 高1px，取 -1.0）

### 21. 日期行颜色是 70% 白，不是纯白
- **证据**：引擎 `const v2, -0x4c000001`（无符号 = `0xB3FFFFFF`）→ `setColor(mDatePaint)`
- **现象**：我们纯白 ⇒ 放大后"更亮更粗"（其实字重相同，是对比度高）
- **修法**：新增 `DATE_COLORS` 证据表 + plan 的 `daterow_color=`
- **效果**：峰值灰度 184 == 官方 184 ✓

### 22. 分隔符宽度不能交给字体
- **证据**：官方「日|周」间隔 8px；我们半角空格 11px（0.4em），换 U+2005 **无效**（仍 11px）
- **修法**：改成「日期段 + `0.286em` 留白 + 星期段」**两段绘制**，整体按矩形中心居中
- **效果**：宽 173 == 173、7 处空隙逐个相同（5/4/6/4/8/13/5）✓

## 八、新增的基础设施

- **「重新同步表盘数据」按钮**（AOD 设置页，绿色行）：强制重跑 `FaceArt.extract` 重建 plan.txt，
  不必再"切到别的表盘再切回来"
- **`PLAN_VER` 8 → 12**：进设置页自动重抽，用户无感
- **四张"证据表"**（都带 `类:行号`）：`FONTS`（字体/族名+样式）、`DATE_COLORS`（日期行颜色）、
  `ROWS`（引擎 dimen 元素）、`BUCKETS`（档位）

## 九、「每日活动」最终指标（501）

```
               x 范围      宽    中心     y 范围     文字像素   均值
OFFICIAL     113..287    175   200.0   429..454    1712     153.5
OURS 501     114..287    174   200.5   428..454    1862     151.5
⇒ 几何差 ≤1px；覆盖率 +9%（fakeBold 后，不加粗是 -19%）
⇒ 逐字步进：1=11 0=17 月=28 2=15 1=11 日=28 周=28 三=28（整数，总宽 174 vs 官方 175）
```

**为什么覆盖率只能逼近不能相等**：时间层是**逐字单字符绘制**（每次一个数字，锚点是引擎给的整数）
⇒ 与官方完全一致；日期行是**8 字连排**，落点由 `measureText` 累加得出 ⇒ 每个字的亚像素相位
与官方不同 ⇒ 抗锯齿边缘差几个百分点。Skia 没有"半档加粗"，所以 1388（细）与 1862（粗）
之间没有更近的档 —— 保留 +9% 的那档。

---

## 十、回滚（更新）

- 逐版 APK 在 `NativeSettingsOpener\dist\`（425 → 501 全在）

### 23. ★ 日期行「画两遍 + 每遍 α 标定」（覆盖率从 ±19% 收到 +1.4%）

- **起因**：用户指出"时间层分毫不差，说明文字本来就能对齐"
- **第一步（被否定）**：改成**逐字绘制 + 累加位置取整**，想消除亚像素相位 —
  实测**完全没有变化**（1862/174 与连排一致）⇒ 证明 Skia 本来就量化到整数栅格，相位不是原因
- **第二步（关键）**：官方墨迹比我们多 23%、边界还宽 1px ⇒ 最像**同一串字画了两遍、第二遍偏 1px**
  - 实测双遍（每遍用声明色 70%）：墨迹数 **1700 vs 官方 1712** ⇒ 假设成立 ✓
  - 但两遍 70% 叠加成 1−(1−0.7)² = 91% ⇒ 过亮（均值 179.9 vs 153.5）
- **第三步（标定）**：用「墨迹总量 = Σ(灰度−背景)」这个公平指标重排
  ```
  每遍 70%（声明 α） ⇒ +19.3%
  每遍 45%          ⇒ −18.5%
  线性内插到能量相等 ⇒ ≈57% ⇒ 57/70 = 0.821（全局比例）
  ```
- **落地**：两遍绘制 + 每遍 α = 声明 α × **0.821**
- **结果**：
  ```
               墨迹总量    相对官方   覆盖像素   x 范围      y 范围
  OFFICIAL    221,722     +0.0%     1727     113..287   429..454
  505         224,909     +1.4%     1673     114..287   429..454
  ⇒ 垂直范围【完全相同】；水平差 1px；覆盖率差 1.4%
  ```
- **通用性**：全局规则（任何声明了颜色的引擎文字层都适用），不是逐盘值

**小结：这一项最终收敛到"墨迹总量 +1.4%、边界 1px 内"，是全轮里最难的一处 ——
难点不在调参，而在**我们看不到官方的绘制调用次数**，只能从像素统计反推。**


### 24. 日期行「分段微调」体系（最终定版 548）

**需求来源**：逐字位置只能靠肉眼收敛，用户逐段给出方向。

**实现**：把日期行拆成**五段独立绘制**，每段一个偏移常量，互不牵连：

| 常量 | 作用 | 最终值 |
|---|---|---|
| `DATE_HEAD1_SHIFT` | "10" 里的 **1**（单字） | −1 |
| `DATE_HEAD_SHIFT` | "10" 整段 | 0 |
| `DATE_MID_SHIFT` | 数字段基准（月/22） | +1 |
| `DATE_MONTH_SHIFT` | "月"（额外） | 0 |
| `DATE_NUM_TRACK` | 数字之间的字距（第 2 位起） | +1 |
| `DATE_DAY_SHIFT` | "日" | +2 |
| `DATE_WEEK_SHIFT` | "周四" | +1 |
| `DATE_CX_NUDGE` / `DATE_CY_NUDGE` | 整行 | −0.5 / −1.0 |

**绘制顺序**：`10` → `月` → 数字（逐位，带 track）→ `日` → `周四`，每段各自 `Math.round` 落点。

---

### 25. 这一段的四条教训（都是踩出来的）

1. **加粗后不要再用 CX/CY 补偿** —— `setFakeBoldText` 会让笔画向外扩、整串重心偏移，
   但用位移去补会连续两轮"过头"（−0.5→−1.5→−1.0、−1→−0.5→0）。宁可接受那点重心变化。
2. **一处遗留的赋值会静默抵消前面的设置** —— 代码里有一句旧实验留下的
   `setFakeBoldText(false)`，把刚开的加粗立刻关掉，表现为"改了完全没变化"。
   （同类：`font_date=` 曾被写进 `if (font_num != null)` 里，activity 永远写不出来。）
3. **一个字的位置问题不能用全局缩放解决** —— 试过 `DATE_SIZE_SCALE = 0.96`（以"1"为锚点等比缩小），
   用户一眼看出"缩得太多、很明显"。一个字的问题只能用那一个字自己的偏移。
4. **拿"手表截图"当基准不稳** —— 应优先用表盘 APK 自带的原生预览 PNG
   （`res/drawable-xhdpi-476x402/*_preview_0.png`，402×476，作者用同一引擎渲染）。
   官方预览量出的逐字步进：数字 ≈17~19、中文 28、「日→周」空隙 4px、墨迹峰值 183。

---

### 26. 最终指标（548）

```
                      宽     y 范围     墨迹量    观感
官方（10月21日 周三）   175   429..454   221,722   —
我们 548（加粗）        176   428..453   262,662   加粗后略重，但位置经逐段校准
我们 538（不加粗）      176   428..453   188,085   偏细
```

**用户最终选择：加粗版（548）** —— 位置已按五段逐一定位到"完全一致"，
字重上"略粗一点点"可接受（不再用位移补偿，避免连锁）。

---

## 十一、AOD 日期行调参备忘（给未来的自己）

```
理想顺序（省时间）：
  1. 先用 APK 自带 preview PNG 量出【官方逐字边界】，别用手表截图
  2. 从引擎 smali 读真正的【字体声明】（可能是系统族名，不是盘内 ttf）与【颜色常量】
  3. 基线用 TextUtil.getTextBaseLine（top/bottom 版）
  4. 分段绘制（前导数字 / 月 / 数字 / 日 / 星期），每段独立偏移
  5. 位置定稿后再考虑字重；加粗后不要再动位移
  6. 每次只改一个常量，改完看用户反馈，别连着改两处
```


### 27. ★ 重大发现：style0 的坐标是「默认配置桶」的值，真机桶可能不同

**证据链（officialbignumbers / 神秘大数字）：**

```
引擎 OfficialBignumbersWatchFaceEngine:1599-1621：
    x = R$dimen.orangesoda_left3 → getDimension → drawText 的 x
    y = R$dimen.orangesoda_top3  → getDimension → drawText 的 **基线**

orangesoda_top3 是分桶的：
    (default)  406 px    ← style0.bin 里写的就是这个默认桶值
    (430x372)  393 px
    (476x402)  437 px    ← 本机（402×476）真正用的值
⇒ 官方基线 437、墨迹底 438 ✓；我们用 style0 的 406 ⇒ 差 31px
```

**为什么只有这一个字段有差**：同族的 `orangesoda_left3`、`orangesoda_hour_top_*`、
`orangesoda_minute_*` 等 default 与 476x402 桶**完全相同**，只有 `top3` 不同 ⇒
不是系统性的缩放，而是**个别字段的桶值被单独改过**。

**唯一可用的通用识别规则（已离线验证唯一性）：**

```
在 resources.arsc 里找「默认桶值 == style0 的 y」且「本机值 ≠ 默认值」的 dimen
  ⇒ 恰好 1 个才采用
  ⇒ officialbignumbers 命中 orangesoda_top3（406 → 437）✓
  ⇒ 另一个 default=406 的 y406 因「本机值也是 406」被排除 ✓
```

**已落地**：`FacePlan.dimenDefaults()`（自写 resources.arsc 解析，只取 dimen 的默认桶值）
+ `inferRowY()`（按上述规则匹配）+ plan 的 `txt_y=` + `StyleView.groupY`。

**尚未在真机验证**：`inferRowY` 目前返回 -1（日志 `planTxt: txtPx=28 txtY=-1`），
说明 arsc 解析或匹配环节还有 bug，需要下一轮继续。

**顺带修掉的两处同类坑**：
- `txt_px=` 曾写在 `daterow` 的 if 里（没有 mDate* 声明的盘整块跳过）—— 第 3 次
- `loadStyle()` 建帧漏传新参数（engineTime / groupPx / groupY 都中过）—— 第 4、5 次


### 28. 文本行的"字重/字体族"微调（收效有限，已停）

**背景**：日期行位置已能推到 1px，但放大对比仍显"略细/略偏"。

**做过的尝试（全部通用机制，无盘名）**：

| 尝试 | 结果 |
|---|---|
| 组文本用盘内声明字体（`Op.tf`）| 字形一致，但字重仍略细 |
| `setFakeBoldText(true)` | 墨量 −20% → +13%，但无"半档"，用户要求回退 |
| 从 dex 推系统字体族（`sys-sans-en`）| 收效甚微 |
| 从 `mDate*` 走通用单串绘制（一个空格作分隔）| 结构统一，但位置微差仍在 |

**结论（诚实记录）**：
```
剩下的 1~2px / 数个百分点的字重差，无法从 APK 里推断出来 ——
引擎最终用的是【运行时解析出来的 Typeface 对象】，它取决于系统字体配置，
APK 里只有族名字符串。继续调只会引入新的回归（今天已经反复验证过这点）。
⇒ 停止在这一层，把精力放回"通用正确性"与"回归验证"。
```

### 29. 撤回所有逐盘微调（用户要求）

全部归零、代码保留但不再生效的常量：

```
DATE_HEAD1_SHIFT / DATE_HEAD_SHIFT / DATE_MID_SHIFT / DATE_MONTH_SHIFT
DATE_NUM_TRACK / DATE_DAY_SHIFT / DATE_WEEK_SHIFT
DATE_CX_NUDGE / DATE_CY_NUDGE / DATE_SCALE_X / DATE_SIZE_SCALE
SEP_RATIO / DATE_LETTER_SPACING / 合成加粗
旧的分段绘制实现（保留在 if (false) 块里备查）
```

同时删除的逐盘表：`GROUP_TEXT_PX`（字号+dy）、`DATE_COLORS`（日期行颜色）、
`FONTS` 表里 activity 的 `date` 行。

**保留的通用机制**（这些是这一轮真正的产出）：

```
① dex 字符串池 + 该盘自己的 dimen   → 文本字号（唯一候选才采用）
② resources.arsc 默认桶 → 本机桶    → 文本基线（唯一候选才采用）
③ dex 里的系统字体族名              → 文本字体（唯一候选才采用）
④ configs JSON 的 mDate*            → 日期行矩形与字号（谁声明谁生效）
⑤ TextUtil.getTextBaseLine 同款基线 + 字体真实 ascent
```


### 30. ★ 修好「AOD 不显示数字」（reanadigi 一类盘）+ 通用记录级诊断

**现象**：reanadigi（面板式数字表盘）AOD 上 HOUR/MINUTE 盒子里**只有一个冒号**，没有数字。

**排查手法（这次新加的通用能力，以后任何盘都能用）**：在 StyleView.build() 的记录循环里加一条
**记录级轨迹**日志（只在进程内前 2 次构建打印）：

    StyleDbg: rec 7 type=5 att=2 area=(17,272) wh=1x1 ops+=1 kind=3 text='2' size=23.0 ay=293.3

ops+=0 的一眼就是「被丢掉的记录」，text='...' 是实际画出来的内容。第一次跑就定位到了元凶。

**根因**：

    rec 5  type=5  att=41  area=(-112,272)  ops+=0   ← 负 x = 右对齐，正是右边 HOUR/MINUTE 盒子
    「HH:MM」整串挂在这一条上，而 fieldText() 不认识 att=41 ⇒ 整条被丢 ⇒ 屏幕只剩背景自带的冒号

**修复**（一行，通用）：fieldText() 补

    case 41: return two(hourOf(d.hour)) + ":" + two(d.minute);

⇒ 影响 4 张盘：camouflagetrend / digitalpower.steel / reanadigi / uranusdial ✓

**同时纠正一个误判**：att 2/3/10/11 在 **type-5** 里是**左边 BPM 盒**的逐位数字，不是时分
（我先按组文本的编码套过来，结果 21:11 画进了 BPM 盒子）⇒ 已从 fieldText 撤回；
组文本路径的 slotOf 仍用 2/3/10/11（那条已被 healthscale 等盘确证）。

---

### 31. att 语义普查（35 张盘，可用于后续继续补表）

离线脚本 verify/verify3/attsurvey.py 扫全部 APK 的 assets/mcu-476x402/*.bin：

**已识别（在用的）**

    type5 att=29 ×11   type5 att=48 ×11   type5 att=18 ×9   type5 att=17 ×5
    type5 att=1  ×5    type5 att=41 ×4    type5 att=70 ×3   type5 att=71 ×2
    type13 att=1 ×5    type13 att=17 ×1

**未识别（12 种、27 条记录、涉及 14 张盘）**

    type13 att=21  ×6   diptyque / mobius / officialbignumbers
    type5  att=33  ×3   album
    type5  att=25  ×3   album
    type13 att=62  ×3   digitalpower.steel / reanadigi / uranusdial
    type5  att=21  ×2   starsmoonsnumber / vibrantmeterorange
    type5  att=62  ×2   xmultifunction
    type5  att=77  ×2   xmultifunction
    type5  att=5   ×2   xmultifunction
    type13 att=77 / 93 / 99 / 94  ×1 each   photographerpointer

StyleView 里这些 att **一个都没有 case**（全部静默跳过）。补每一条都需要一张
「缺了它就看得出」的盘 + 与官方真机对比 ⇒ 无法批量猜。

---

### 32. 已评估并否决：「按名字模式从 dimen 找时间锚点」

**想法**：从盘自己的 R.dimen 名字里按模式还原时间锚点
（hour.*(x|left) / minute.*(x|left) / (hour|minute|time).*(y|top|base) / .*size）。

**离线验证（activity）**：完美命中，值与逐盘表**完全一致**

    high_hour_x=136  low_hour_x=170  high_minute_x=232  low_minute_x=266  time_y=411  text_size=53

**但 35 张盘全量普查（verify/verify3/cover2.py）**：

    完整命中 : 1 / 35   （activity —— 本来就已经能用）
    部分命中 : 14
    完全没有 : 20
    ⇒ 覆盖率 3%，净收益 ≈ 0 ⇒ 不做

---

### 33. 已评估并否决：子表盘针随步数摆动

官方 healthscale 的 STEPS/KCAL 两根小针**确实随步数摆动**（用户真机确认），但驱动它需要当日步数：

| 路 | 结果 |
|---|---|
| 健康服务 HealthProvider | 签名墙（47/47 signature not match）✗ |
| 硬件 TYPE_STEP_COUNTER | 注册成功（sensor=Step_Sensor），但它是 **non-wakeup + on-change**：熄屏不回调、只在步数变化时回调；且「当日基线」与官方起算点不同 ⇒ 无法与官方同步 |

**用户决定：不做，小指针保持固定装饰（0° = 正上方）。** 相关实验代码（临时 StepCounter.java、
设置页/无障碍服务里的挂载、诊断日志）已全部撤回，事实记录保留在 StyleView 的 case 89/91 注释里。


### 34. ★ 重大方向验证：可以直接在 AOD 进程里跑官方表盘引擎

**动机**：合成方案（解析 style0 / att 语义 / 分桶 dimen / UFL 字体 / 预览校准）本质上是在**模拟**
引擎已经会做的事，覆盖率和保真度都受限于逆向程度。于是验证了另一条路：**直接运行官方引擎**。

**实测结论（探针 EngineProbe / EngineRender）：**

    ✓ DexClassLoader(HeyLauncher.apk + 表盘.apk) 能加载整个 watchface 框架
    ✓ com.heytap.wearable.support.watchface.base.BaseWatchFaceEngine 等框架类可加载
    ✓ 表盘自己的引擎类可加载并**实例化成功**，例如：
        com.heytap.wearable.watchface.reanadigi.RenadigiWatchFaceEngine
        com.heytap.wearable.watchface.impl.activity.DailyActivitiesWatchFaceEngine
        com.heytap.wearable.watchface.officialbignumbers.OfficialBignumbersWatchFaceEngine
    ✓ 构造器只要一个 Context：(android.content.Context)
    ✓ onActive() / onDrawBackLayer(Canvas, Rect) 可调用（onDrawBackLayer 曾返回 ok）

**实测两个坑：**

    ① 引擎构造器会 new Handler() ⇒ 必须在有 Looper 的线程（HandlerThread）里跑，
       否则 java.lang.RuntimeException: Can't create handler inside thread ... Looper.prepare()
    ② 直接 new Engine 是**错的入口**：onCreate 会 NPE（WatchFaceLayout.getWatchFaceKey() 为 null）
       —— 真正的入口是表盘的 **WatchFaceLayout 子类**：
         WatchFaceLayout(Context, int styleIndex)
         abstract WatchFaceEngine createEngine(Context)
         onCreate() / onLifecycleChanged(int) / onEvent(int, Bundle)
       WatchFaceConfig 里还有 setStyles/setWidgets/setCurrentStyleIndex 等字段，
       说明布局与样式都是**由 Layout 装载并注入**给引擎的。

**产物**：

    src/.../EngineProbe.java    探针（列类/构造器/方法签名）
    src/.../EngineRender.java   用引擎渲染预览图（layout-first 已接好，待跑通）
    输出：/sdcard/Android/data/com.watch.nativesettings/files/engine_preview/<face>.png

**约束**：**合成链路完全未改动**，EngineRender 是独立文件，只做验证与预览。

**下一步（唯一待办）**：把 Layout-first 跑通 —— new Layout(ctx,0) → onCreate() → createEngine() →
引擎生命周期 → onDrawBackLayer 出图。跑通后可以把 AOD 切到这条路线，合成方案保留作兜底。


### 35. ★★★ 设备已 Root（永久），多个平台限制被解除

**手段**：`oppowatch2-root-v7` 工具包（fastrpc UAF 内核提权链）——载体 App `com.gc.p2` 的
`libp2probe.so` 拿 uid=0，命中后在窗口内把 v7 boot 镜像 dd 进 boot 分区（带回读校验）。

**结果（已验证）**：

    FLASHKEY stage=guard boot_sum=0xfde4696c expected=0xfde4696c verdict=ok
    GUARD stage2: MATCH -> flashing
    FLASHKEY stage=write bytes=33554432 errno=0
    FLASHKEY stage=readback bytes=33554432 mismatching_chunks=0
    FLASHKEY done result=flashed

    ro.debuggable        = 1        （adb 直接以 uid=0 运行）
    service.adb.tcp.port = 5555     （无线 adb）
    service.adb.root     = 1
    id                   = uid=0(root)
    getenforce           = Permissive（且 setenforce 1/0 双向可用）

**执行环境备忘（重要，下次复现用）**：

    ① 本机没有 bash ⇒ 装了 Git for Windows 到 verify/tools/git（MinGit 精简版不带 bash，必须完整安装包）
    ② adb 必须在可写 TEMP 下运行，否则 daemon 起不来：
         cannot open ...\Temp\adb.log: Permission denied ⇒ device not found
       解决：启动前设 $env:TEMP/$env:TMP 到工作目录，再 bash auto_root.sh
    ③ 必须设 RC_SERIAL=6430b39e（脚本默认 fcf6458f）；脚本会打印「后续所有命令已钉定序列号」
    ④ 载体 App 的 flash 动作由 .so 实现，读 /data/local/tmp/flash_action：
         flash_guarded（脚本默认，带 FNV 守卫）/ flash / backup / flash_rec
       过程写到 /data/local/tmp/flash_stage.txt（宿主机可实时看进度）
    ⑤ 首轮命中但 flash_stage=0 ⇒ 那次窗口没走到 preload 分支；再跑一轮即可（第二轮成功）

**解除了哪些限制**：

    · 无障碍截图（本机固件 capabilities=1）—— 现在 root 下 screencap 可用 ⇒ 自动校准可落地
    · 健康数据签名墙（HealthProvider signature not match）—— /data 可读，STEPS/KCAL 可取真值
    · 系统组件（HeyUIEngine / launcher odex）—— 可读，UFL 位图字体与 WatchFaceService 可继续研究
    · adb 只有 USB —— 无线 adb tcp 5555

**设备安全约定**：多设备共存（手表 6430b39e / 手机 PJE110=bdb8de3e），所有命令必须带 -s 6430b39e。

- **基准可用版本**
  - **461**：healthscale 结构/字体/降白/指针全部对齐
  - **497**：每日活动 日期行几何对齐（无色修正、字细）
  - **501**：每日活动 日期行几何+颜色+粗细（当前最新，推荐）

