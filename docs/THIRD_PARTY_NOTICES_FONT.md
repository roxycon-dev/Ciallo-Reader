# 第三方字体声明（Third-Party Font Notices）

## 当前打包方案：UI、原生画布及阅读正文

两套字体均按 **SIL Open Font License 1.1** 随应用分发。API 26 及以上在
`AppFonts.kt` 用同一套可变子集注册 300 / 400 / 500 / 600 / 700 / 800，
常规字重仍为 400。Android 7.0 / 7.1（API 24 / 25）只加载原有静态
Regular OTF，由平台按需合成粗体，不宣称有原生六档字重。
系统等宽、用户导入字体和阅读字体偏好编号不变。分段标签、无封面书名和作者
由 Compose 的字族解析器传入 Android Canvas；档案编号继续使用等宽体。
两套子集均保留原来的 4,357 个 Unicode 码位（GB2312 一级汉字 3,755 个、
可打印 ASCII 95 个），其他字符由 Android 回退字体补齐。

### 上游与许可

- [Google Fonts / Noto Sans SC 2.004-H2](https://raw.githubusercontent.com/google/fonts/main/ofl/notosanssc/NotoSansSC%5Bwght%5D.ttf)：
  Adobe 2014–2021，保留字体名 Source，原轴 100–900。
  [上游 OFL](https://raw.githubusercontent.com/google/fonts/main/ofl/notosanssc/OFL.txt)
  随包路径 `app/src/main/assets/fonts/OFL-NotoSansSC.txt`。
- [Google Fonts / Noto Serif SC 2.003-H1](https://raw.githubusercontent.com/google/fonts/main/ofl/notoserifsc/NotoSerifSC%5Bwght%5D.ttf)：
  字体内嵌版权 Adobe 2017–2024，原轴 200–900。
  [上游 OFL](https://raw.githubusercontent.com/google/fonts/main/ofl/notoserifsc/OFL.txt)
  的文件首行另列 Google 2012；随包 `app/src/main/assets/fonts/OFL-NotoSerifSC.txt`
  保留原文，不覆盖字体中的版权署名。

仅改变字形子集和轴范围；保留原字体 name ID 0、5、13、14（版权、版本及许可），
保留随包 OFL 全文。上游分支可能更新，复现时必须核对以下 SHA-256。

| 文件 | 字节 | SHA-256 |
| --- | ---: | --- |
| 原始 NotoSansSC[wght].ttf | 17,772,300 | `a3041811a78c361b1de50f953c805e0244951c21c5bd412f7232ef0d899af0da` |
| 原始 NotoSerifSC[wght].ttf | 25,125,512 | `050080d9255a86808f2945bffac582b31ef32bc36411ce29563b4961670c66f9` |
| 打包 noto_sans_sc_variable.ttf | 2,758,196 | `92ee4da9fcead09afd06cacf909e05efd08204d87ed3dde23b3d87beca046194` |
| 打包 noto_serif_sc_variable.ttf | 3,711,352 | `38a3ae7fc9c902986a85dc6566cd13e333934ce14a67aca679478576fa21052a` |
| 保留 noto_sans_sc_regular.otf | 859,944 | `5941608ee5d4c6f589eaafbbe8cbf1cafa50d2ea9352bdf31f60f2f309beca34` |
| 保留 noto_serif_sc_regular.otf | 1,202,520 | `b57ed172896c0d0693fd07d2023b5fc1e974b9146f67e68e4d25dac5b721bb56` |

原有 400–700 两份可变子集分别为 2,012,296 和 2,785,580 字节。拓宽后原始文件
合计增加 1,671,672 字节，这不是 APK 的实际增量。两套字体的常规字重按全码表
比对，字宽和轮廓坐标均无变化；原有 500/600/700 的轮廓坐标变化在
1.38/1000 em 内，源于重新归一化的定点舍入。

### 本批改动的实测打包体积与渲染

对比同平台、同配置、重新生成的非增量 Debug APK（Android 1.7.2.1，
提交 df530d48 对本地第一批改动；不是 Release 包）：

| 项目 | 原始 | 新版 | 差额 |
|---|---:|---:|---:|
| 两个可变字体，文件本身 | 4,797,876 B | 6,469,548 B | +1,671,672 B |
| 同两个字体，APK 内实际压缩条目 | 3,000,316 B | 4,048,067 B | +1,047,751 B |
| 整个 Debug APK，含同期代码改动 | 61,240,282 B | 62,297,614 B | +1,057,332 B |

原始可变子集 SHA-256：Sans
`1357b3b43b8c086e2009dae84ad7aa21ba7c801010e32ae1dfddec94fe6fe375`，
Serif `87fbc70e4929c7c0d5b8eee09b87ce837f8c1d34a0782245d10e4bb72c209e23`。
两份静态字库 SHA-256 不变；APK 仍含两份 OFL。
`CrystalTypographyTest` 用 Robolectric Native API 28、34 分别调用
Compose BasicText 和 Android Canvas 实画「书架 Aa08」。
两个字族均通过 800 墨量高于 300 至少 10% 的断言；这是模拟环境验证，
不代表 API 24/25 静态字库有可变字重，也不代表所有真机的字体栅格化表现。

### 离线复现

将上面两份原始字体按下方脚本所列文件名放入 `font-input/`。安装
`fontTools==4.61.1` 后从项目根运行。输出至独立目录 `font-output/`；
核对两个输出摘要后才可更新资源，不覆盖 API 24/25 的两个 OTF。

```python
# Python 3; fontTools==4.61.1. Run from project root, with both
# upstream *.ttf files (named as below) under a new local font-input/ folder.
from pathlib import Path
from hashlib import sha256
from fontTools import subset
from fontTools.ttLib import TTFont
from fontTools.varLib.instancer import instantiateVariableFont

fonts = Path("app/src/main/res/font")
out = Path("font-output")
out.mkdir(exist_ok=True)
for kind, digest in {
    "Sans": "a3041811a78c361b1de50f953c805e0244951c21c5bd412f7232ef0d899af0da",
    "Serif": "050080d9255a86808f2945bffac582b31ef32bc36411ce29563b4961670c66f9",
}.items():
    name = "noto_" + kind.lower() + "_sc"
    codepoints = sorted(TTFont(fonts / (name + "_regular.otf")).getBestCmap())
    source = Path("font-input") / ("Noto" + kind + "SC.ttf")
    assert sha256(source.read_bytes()).hexdigest() == digest
    var = TTFont(source, recalcTimestamp=False)
    options = subset.Options()
    options.name_IDs += [13, 14]
    options.ignore_missing_unicodes = False
    job = subset.Subsetter(options=options)
    job.populate(unicodes=codepoints)
    job.subset(var)
    instantiateVariableFont(var, {"wght": (300, 400, 800)}, inplace=True)
    var.recalcTimestamp = False
    target = out / (name + "_variable.ttf")
    var.save(target)
    check = TTFont(target)
    assert sorted(check.getBestCmap()) == codepoints and len(codepoints) == 4357
    axis = check["fvar"].axes[0]
    assert (axis.minValue, axis.defaultValue, axis.maxValue) == (300, 400, 800)
    print(target, sha256(target.read_bytes()).hexdigest())
```

---

## 历史记录：最初仅正文引入 Regular OTF

下列第 1–5 节是静态字体初次引入时的归档说明，含当时的 APK 体积和 UI 范围；
与当前应用的差异以本文首节为准。

本 App 的**阅读正文字体**随 APK 一起分发，以保证所有安卓机型上的中文字形完全一致
（不依赖各厂商自带的 MiSans / HarmonyOS Sans / OneUI Sans 等系统字体）。

> 涉及的源文件只有两个，便于审计：
> - `app/src/main/res/font/`（打包的字体子集）
> - `app/src/main/java/com/example/ui/theme/AppFonts.kt`（接线点）

---

## 1. Noto Serif SC

| 项目 | 内容 |
| --- | --- |
| 字体名称 | Noto Serif SC |
| 字重 | Regular（400） |
| 版本 | notofonts/noto-cjk `main` 分支（SubsetOTF/SC） |
| 官方主页 | https://fonts.google.com/noto/specimen/Noto+Serif+SC |
| 许可证 | **SIL Open Font License 1.1** |
| 许可证全文 | https://scripts.sil.org/OFL |
| 许可证文件 | https://github.com/notofonts/noto-cjk/blob/main/Serif/LICENSE |
| 获取地址 | `https://cdn.jsdelivr.net/gh/notofonts/noto-cjk@main/Serif/SubsetOTF/SC/NotoSerifSC-Regular.otf` |

打包文件：`app/src/main/res/font/noto_serif_sc_regular.otf`

---

## 2. Noto Sans SC

| 项目 | 内容 |
| --- | --- |
| 字体名称 | Noto Sans SC |
| 字重 | Regular（400） |
| 版本 | notofonts/noto-cjk `main` 分支（SubsetOTF/SC） |
| 官方主页 | https://fonts.google.com/noto/specimen/Noto+Sans+SC |
| 许可证 | **SIL Open Font License 1.1** |
| 许可证全文 | https://scripts.sil.org/OFL |
| 许可证文件 | https://github.com/notofonts/noto-cjk/blob/main/Sans/LICENSE |
| 获取地址 | `https://cdn.jsdelivr.net/gh/notofonts/noto-cjk@main/Sans/SubsetOTF/SC/NotoSansSC-Regular.otf` |

打包文件：`app/src/main/res/font/noto_sans_sc_regular.otf`

---

## 3. 修改说明（子集化）

两个文件均为原始字体的**子集化**产物，由 `fontTools` 的 `pyftsubset` 生成，脚本见
`.workbuddy/gen_subset.py`（生成字符表）与 `.workbuddy/run_subset.py`（执行子集化）。

### 3.1 保留的字符集

| 类别 | 内容 | 数量 |
| --- | --- | --- |
| GB2312 一级汉字 | 0xB0A1–0xD7F9 区，覆盖率 100%（3755/3755） | 3755 |
| ASCII | U+0020–007E（拉丁字母、数字、半角标点） | 95 |
| Latin-1 补充 | U+00A0–00FF（é ü ° · « » 等） | — |
| Latin Extended-A | U+0100–017F（含 ā á Ǎ 等拼音声调字母） | — |
| 通用标点 | U+2010–2027、U+2030–205E（破折号、引号、省略号、千分号等） | — |
| 箭头 | U+2190–21FF | — |
| 带圈数字 | U+2460–24FF（①②③） | — |
| CJK 标点 | U+3000–303F（。、《》「」【】·～等） | — |
| 全角字符 | U+FF01–FF65（，．！？（）：； 及全角英数） | — |

合计请求码位 **4581** 个；子集实际输出 **4357** 个 cmap 码位，差值是源字体
（SC 子集）本身不含的少数 Latin-Extended 字母与箭头符号，阅读场景下由系统
fallback 补齐，不影响中文显示。

### 3.2 子集化参数

```
pyftsubset <src>.otf \
  --text-file=subset_chars.txt \
  --output-file=<out>.otf \
  --no-hinting \
  --layout-features=ccmp,locl,liga,clig,kern,palt,vert,vrt2,rlig,calt \
  --drop-tables+=DSIG,LTSH,VDMX,hdmx,PCLT,BASE \
  --glyph-names \
  --no-subset-tables+=name
```

- 保留 `GSUB` / `GPOS` 的常用排版特性：连字、字距调整、CJK 竖排标点替换
  （`vert` / `vrt2`）；实测保留它们只增加约 47 KB。
- 未做任何字形轮廓改动，未重命名字体（OF L 允许的修改均已按许可证要求保留
  版权声明，见 `name` 表 0 号记录）。
- 输出格式沿用原始字体的 **CFF/OTF**（相比转为 glyf/TTF 体积更小）。

### 3.3 体积与 APK 增量（实测）

| 项目 | 字节数 | 说明 |
| --- | --- | --- |
| `noto_serif_sc_regular.otf` | 1,202,520 B（1,147 KB） | 子集后（未压缩） |
| `noto_sans_sc_regular.otf` | 859,944 B（840 KB） | 子集后（未压缩） |
| 合计（未压缩） | 2,062,464 B（1.97 MB） | 源字体合计 19.29 MB |
| APK 内 `res/9h.otf`（= serif） | 985,296 B | aapt2 deflate 压缩后 |
| APK 内 `res/oN.otf`（= sans） | 735,643 B | aapt2 deflate 压缩后 |
| **字体在 APK 中的净占用** | **1,720,939 B（1.641 MB）** | 这是增量的主体 |

`python .workbuddy/build.py release` 前后对比：

| 指标 | 数值 |
| --- | --- |
| 基线 `app-release.apk` | 20,796,927 B（19.833 MB） |
| 新增后 `app-release.apk` | 22,533,879 B（21.490 MB） |
| **增量** | **1,736,952 B = 1.656 MB** |
| 预算上限 | 3.00 MB → **PASS**（余量 1.34 MB） |

增量归因（按 APK zip 条目逐项比对）：字体 1,720,939 B + `resources.arsc` 256 B +
其余条目合计 15,559 B = 1,736,952 B。

---

## 4. 覆盖范围与回退策略

- **只替换阅读正文字族**：`prefs.fontFamilyIndex` 的 0（默认）/ 1（衬线）/
  2（黑体）三档走上述打包字体；3（等宽）保持系统等宽族；4（自定义 TTF）
  原样走 `Typeface.createFromFile`，未被改动。
- **UI 界面字体未改动**，仍使用系统通用字族，避免全 App 中文观感的回归风险。
- **生僻字**：不在子集中的汉字由 Android 的 Typeface fallback 链自动补齐
  （自定义字体同样受 fallback 机制保护），**不会显示为豆腐块**。
- **加载兜底**：`AppFonts.bundledFontFamily()` 在资源 id 无效或构造异常时
  退回原系统通用字族，任何情况下都不会崩溃或空白。

---

## 5. 再分发合规性

- 两款字体均为 **SIL OFL 1.1**：允许自由使用、修改、再分发（含商业用途），
  也允许随应用捆绑分发。
- 许可证第 4 条要求：再分发时须保留版权声明与许可证全文。本文件即为该声明；
  `name` 表 0 号记录（Copyright）在子集化时被完整保留（`--no-subset-tables+=name`）。
- **未使用**任何不可再分发的系统字体（如 Microsoft YaHei / SimSun）。
