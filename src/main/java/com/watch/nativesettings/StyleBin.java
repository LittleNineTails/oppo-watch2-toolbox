package com.watch.nativesettings;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * v6.19.66：表盘 APK 里 {@code assets/mcu-<H>x<W>/style<N>.bin} 的只读解析器。
 *
 * 只做「结构解析」这一件事：全局头 → 记录表 → 数据段图像块。不做业务判断（谁的数字槽、
 * 谁是底图都不在这里决定），也不写任何文件。任何异常或结构自检不通过一律返回 null，
 * 调用方按「这个表盘没有 style」处理——换表盘流程绝不能因为一个坏文件崩掉。
 *
 * 布局（已确证：OPPO 自家写盘类反编译 + 56/56 样本实测，详见 verify/STYLE0_FORMAT.md）：
 * <pre>
 * [0,24)               全局头 {u32 magic, u32 widgetNum, u32 secondHeadLen, u32 datLen,
 *                              u8 res, u8 dynamicFontNum, u16 res, u32 res}
 * [24, 24+headLen)     记录表：widgetNum 条，每条 24B 头 + 体；头里 u16 mLength = 本条总字节数
 * [24+headLen, EOF)    数据段：图像块首尾相接
 *                      块 = u16 w, u16 h, u16 fmt, u16 res, u32 size(=光栅字节数+4), 光栅, u32 crc32
 * </pre>
 * 文件长 == 24 + secondHeadLen + datLen（本类把它当硬自检，不满足就返回 null）。
 */
final class StyleBin {

    private StyleBin() {
    }

    private static final int HEAD = 24;

    /** 已确证的类型（体布局见 STYLE0_FORMAT.md §3）。 */
    static final int T_STATIC = 1;          // 静态图 40B
    static final int T_ROTATION = 2;        // 旋转图/指针 44B
    static final int T_INDICATOR = 3;       // 同位多图 / 数字字模组 36+4n
    static final int T_TEXTBOX = 5;         // 文本框 56B（体 32）
    static final int T_RING = 6;            // 圆环进度 76B（体 52）
    static final int T_BAR = 7;             // 两点色条 52B（体 28）
    static final int T_BG = 9;              // area+align+16B 尾（尾部语义未确证）
    static final int T_TIMETEMPLATE = 10;   // 时间模板 32B
    static final int T_COMPLICATION = 11;   // 复杂功能槽位 76B（体 52）
    static final int T_GROUPTEXT = 13;      // 组合文本行 52+12n
    static final int T_UNKNOWN14 = 14;      // 未确证（体 20）
    static final int T_JUMP = 15;           // 热区/跳转 40B

    /** 素材目录（名是「高x宽」，别当宽高用）。 */
    private static final String DIR0 = "assets/mcu-476x402/";
    private static final String DIR1 = "assets/mcu-430x372/";

    /** 一条记录（24B 头 + 体）。未确证类型只填头，体字段一律不猜。 */
    static final class Rec {
        int type, att, index, len, id, frameId;
        boolean known = true;               // false = 类型未确证（5/6/7/11/14）
        /**
         * 体坐标（素材坐标系；-1 = 该类型没有这个字段）。
         *
         * <p><b>按 i16 读</b>：官方 `WidgetArea.mX/Y` 是 `writeWord(int)`，<b>允许负数</b>——
         * 官方 style0.bin 的 type-13 实例是 `0xFFBE` = i16 的 <b>−66</b>。当 u16 读会变成 65470，
         * 与「−66 的框大部分在画布外」是两种完全不同的语义。原始无符号值另外保留在
         * {@link #xU}/{@link #yU}，需要字节级复核时用。</p>
         */
        int x = -1, y = -1;
        int xU = -1, yU = -1;               // 同一字段的原始 u16（未减符号）
        int w = -1, h = -1;                 // 体尺寸（area 类类型才有；非负，按 u16）
        int alignStyle = -1, alignWidget = -1;
        int count = -1;                     // type3 = 图片个数；type13 = 子文本框数；type15 = jumpId
        int[] picOffsets;                   // 图像块偏移（相对数据段起点），仅 type1/2/3
        /**
         * type2（{@code WidgetRotationPic} / 指针）的 4 个字段，官方写盘顺序
         * {@code addHandBitmap}: X Y AlignStyle AlignWidget (8) + Rx Ry StartAngle EndAngle (8)
         * + PicOffset(u32) (4) = **body 20 B / 记录 44 B**。
         * 本类 v6.19.66 只读了 {@code PicOffset@+16}，把指针半径与起止角整段丢掉了。
         */
        int rx = -1, ry = -1, startAngle = -1, endAngle = -1;

        /**
         * type13 子文本框（每个恰好 12B）：{@code att, index0, index1, index, digitEn, fontDigit, res(2B)}。
         * 顺序 = 官方写盘顺序 = 绘制顺序。语义见 FacePlan（只有 att 的枚举含义已确证）。
         */
        int[] tAtt, tIndex0, tIndex1, tIndex, tDigitEn, tFontDigit;

        /** type 5 文本框体的已解析字段（null = 本条不是 type 5 / 体长不足）。 */
        T5 t5;
        /** type 10 时间模板：{@code addTimeTemplate(mIndex, mColor)}，无坐标。 */
        int tmplIndex = -1, tmplColor = 0;
        /** type 6 圆环体的已解析字段。 */
        Ring ring;
        /** type 7 两点色条体的已解析字段。 */
        Bar bar;

        /**
         * type 5 {@code WidgetTextBox}（体 32 B）——【已确证】官方写盘类
         * {@code WatchFaceResourceStyle$WidgetTextBox.toBytes()}，字段逐字节对照见
         * verify/STYLE0_FORMAT.md §3.8（103/103 条体长恰为 32）。
         */
        static final class T5 {
            int color;              // +12 u32 ARGB 字色
            int size;               // +16 u8  字号（像素）
            int fontAlign;          // +17 u8  文字对齐（实测 0/1/2）
            int fontDigit;          // +18 u8
            int fontIndicate;       // +19 u8
            int fontIndex;          // +20 u16 动态字模索引，65535 = 不用字模
            int fontStyle;          // +22 u8
            int fontBold;           // +23 u8（写盘方默认 50）
            int rotation;           // +24 u16
        }

        /**
         * type 6 圆环进度（体 52 B）——布局【已确证·实测 4 条 + 官方预览逐像素反查】，
         * 语义【推测-强】：见 verify/STYLE0_FORMAT.md §3.10、style_type56711_14.md §3。
         */
        static final class Ring {
            int start = 0;          // +16 u16 起始角（**0.1° 单位**：样本 endAngle=3600 == 360°）
            int end = 3600;         // +18 u16 结束角
            int track;              // +20 u32 轨道色（+24 是它的重复）
            int prog;               // +28 u32 进度色（+32 是它的重复）
            int stroke;             // +44 u8  笔宽（样本 14）
        }

        /**
         * type 7 两点色条（体 28 B）——布局【已确证·实测 + IoU 0.955~0.975】，
         * 语义【推测-强】：见 verify/STYLE0_FORMAT.md §3.11。
         */
        static final class Bar {
            int x2, y2;             // +4/+6 u16 线段另一端点（+0/+2 是首端点，即 Rec.x/y）
            int track;              // +8  u32
            int prog;               // +16 u32
            int stroke;             // +24 u8  线宽（372 屏 56 / 402 屏 60）
        }
        /** type13 记录尾：LanMask/FontColor 各 4B，Rotation/Rotation 后 1B×3 + 3B 保留。 */
        int tLanMask, tFontColor, tRotation, tFontSize, tModeMask, tFontSpace;
    }

    /** 数据段里的一个图像块。 */
    static final class Img {
        int rel;                            // 相对数据段起点的偏移
        int abs;                            // 文件内绝对偏移
        int w, h, fmt, size;

        int raster() {
            return size - 4;
        }

        int total() {
            return 12 + size;
        }
    }

    /** 一个 style 文件的解析结果。 */
    static final class Bin {
        String path = "";
        byte[] data;
        int magic, widgets, recordBytes, payloadBytes, payloadOffset, dynFontNum;
        List<Rec> recs = new ArrayList<Rec>();
        List<Img> imgs = new ArrayList<Img>();      // 数据段顺扫（含没有被任何记录引用的块）
        List<Integer> unknown = new ArrayList<Integer>();   // 出现过的未确证类型（每条记录一项）

        /** 按数据段相对偏移取图像块；越界/非法返回 null。 */
        Img chunk(int rel) {
            return chunkAt(this, payloadOffset + rel);
        }

        /**
         * 图像块的**光栅字节**（逐行、无行填充、无压缩，长度 = w*h*每像素字节）。
         *
         * 这是字形/位图导出的唯一入口：本类仍然只做解析，不写文件、不做业务判断
         * （导出与 PNG 编码在 FacePlan）。越界/非法返回 null —— 调用方按「拿不到」处理。
         */
        byte[] raster(Img im) {
            if (data == null || im == null) {
                return null;
            }
            int n = im.raster();
            int p = im.abs + 12;
            if (n <= 0 || p < 0 || p + n > data.length) {
                return null;
            }
            byte[] out = new byte[n];
            System.arraycopy(data, p, out, 0, n);
            return out;
        }

        /**
         * 光栅 → ARGB 像素（见 STYLE0_FORMAT.md §2.1 的 format 分支）。
         *
         * <ul>
         *   <li>9 = **8bit 灰度**（v6.19.75 更正）。<b>不是</b> ALPHA_8 覆盖率掩膜：字形块的 8bit
         *       在笔画内部**纵向恒定、横向单调递减**（officialbignumbers 476x402 实测 245→144，
         *       430x372 实测 254→145；覆盖率掩膜的内部应当是 255 整，就像 res 的 ic_number_*.png）。
         *       也就是说这 8bit **就是官方那条渐变的亮度**（官方预览的数字剖面与它逐点吻合）。
         *       所以按「不透明灰度」还原：{@code A=255, R=G=B=值}。
         *       上一轮按「白 + alpha」还原，虽然叠在纯黑底上观感接近，但语义是错的
         *       （一旦底下不是纯黑就会洗成白），且 res 侧根本没有渐变可用 —— 见
         *       verify/plan_dump/ph_evidence.txt 的逐像素实测。</li>
         *   <li>4 = RGB565、6 = <b>ABGR4444</b>、1 = 原样 BGRA8888。</li>
         *   <li><b>6 是 ABGR4444 而不是 ARGB4444</b> —— 2026-10-20 真机对照实测：
         *       {@code healthcodeblack} 的官方预览 PNG 是 R-dominant(224,1,1)，
         *       它的 fmt=6 块按 ARGB4444 解得 (0,0,172) 蓝、按 ABGR4444 解得 (172,0,0) 红；
         *       {@code uranusdial} 官方预览 R-dominant(201,0,0)，
         *       同样只有 ABGR4444 与之一致。两个独立样本同向 ⇒ 低位是 R。
         *       证据：{@code verify\colorcheck\}。红蓝互换在纯白/灰内容上看不出来，
         *       所以只有"带颜色的"表盘才暴露 —— 表现为"有的表盘颜色不对"。</li>
         *   <li><b>其它 format 一律返回 null（不猜）</b>：宁可让调用方回退旧路径。</li>
         * </ul>
         */
        int[] argb(Img im) {
            byte[] r = raster(im);
            if (r == null || im.w <= 0 || im.h <= 0 || im.w > 4096 || im.h > 4096) {
                return null;
            }
            int n = im.w * im.h;
            int[] out = new int[n];
            switch (im.fmt) {
                case 9:
                    if (r.length < n) {
                        return null;
                    }
                    for (int i = 0; i < n; i++) {
                        int v = r[i] & 0xFF;            // 灰度值 = 官方渐变的亮度
                        out[i] = 0xFF000000 | (v << 16) | (v << 8) | v;
                    }
                    return out;
                case 4:
                    if (r.length < n * 2) {
                        return null;
                    }
                    for (int i = 0; i < n; i++) {
                        int v = (r[i * 2] & 0xFF) | ((r[i * 2 + 1] & 0xFF) << 8);
                        int cr = (v >> 11) & 0x1F, cg = (v >> 5) & 0x3F, cb = v & 0x1F;
                        out[i] = 0xFF000000 | ((cr << 3 | cr >> 2) << 16)
                                | ((cg << 2 | cg >> 4) << 8) | (cb << 3 | cb >> 2);
                    }
                    return out;
                case 6:
                    if (r.length < n * 2) {
                        return null;
                    }
                    for (int i = 0; i < n; i++) {
                        int v = (r[i * 2] & 0xFF) | ((r[i * 2 + 1] & 0xFF) << 8);
                        // RGBA4444（按字面序）：[15:12]=R、[11:8]=G、[7:4]=B、[3:0]=A。
                        // 真机实测（verify/colorcheck，healthscale 的 101x100 周几环块）：
                        //   本解法 → 不透明 27.6%、平均色 (193,193,193) = 官方预览里的白字环 ✓
                        //   A 取高 4 位 → 不透明 47.3%、平均色 (254,254,117) 黄 ✗（会画成实心块）
                        //   R/B 互换  → (117,254,254) 青 ✗（用户截图的"青色实心圆"正是这个）
                        int cr = (v >> 12) & 0xF, cg = (v >> 8) & 0xF, cb = (v >> 4) & 0xF, a = v & 0xF;
                        out[i] = ((a * 17) << 24) | ((cr * 17) << 16) | ((cg * 17) << 8) | (cb * 17);
                    }
                    return out;
                case 1:
                    if (r.length < n * 4) {
                        return null;
                    }
                    for (int i = 0; i < n; i++) {
                        // 原样 BGRA/Bitmap 字节序：写盘代码直接把 int[] 内存倒出来（小端）⇒ B,G,R,A
                        out[i] = ((r[i * 4 + 3] & 0xFF) << 24) | ((r[i * 4 + 2] & 0xFF) << 16)
                                | ((r[i * 4 + 1] & 0xFF) << 8) | (r[i * 4] & 0xFF);
                    }
                    return out;
                default:
                    return null;
            }
        }

        boolean hasUnknown() {
            return !unknown.isEmpty();
        }

        /** 未确证类型的出现情况，形如 "5x6 7x4"（供日志/plan.txt 注释用）。 */
        String unknownText() {
            if (unknown.isEmpty()) {
                return "";
            }
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < unknown.size(); i++) {
                int t = unknown.get(i).intValue();
                int n = 1;
                while (i + 1 < unknown.size() && unknown.get(i + 1).intValue() == t) {
                    i++;
                    n++;
                }
                if (b.length() > 0) {
                    b.append(' ');
                }
                b.append(t).append('x').append(n);
            }
            return b.toString();
        }
    }

    // ======================= 读小端 =======================

    private static int u16(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8);
    }

    /** 同一段字节按**有符号** 16 位读（官方 {@code writeWord(int)} 允许负数，见 {@link Rec#x}）。 */
    private static int i16(byte[] b, int o) {
        return (short) u16(b, o);
    }

    private static int i32(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8) | ((b[o + 2] & 0xFF) << 16)
                | ((b[o + 3] & 0xFF) << 24);
    }

    // ======================= 解析 =======================

    /** 解析一个 style 文件；结构自检不通过或任何异常 → null。 */
    static Bin parse(byte[] b) {
        try {
            if (b == null || b.length < HEAD) {
                return null;
            }
            Bin bin = new Bin();
            bin.data = b;
            bin.magic = i32(b, 0);
            bin.widgets = i32(b, 4);
            bin.recordBytes = i32(b, 8);
            bin.payloadBytes = i32(b, 12);
            bin.dynFontNum = b[17] & 0xFF;
            if (bin.widgets <= 0 || bin.widgets > 4096 || bin.recordBytes < 0 || bin.payloadBytes < 0) {
                return null;
            }
            bin.payloadOffset = HEAD + bin.recordBytes;
            if (bin.payloadOffset + bin.payloadBytes != b.length) {
                return null;                    // 24 + 二级头 + 数据段 != 文件长：不信这个文件
            }
            int off = HEAD;
            for (int i = 0; i < bin.widgets; i++) {
                if (off + HEAD > bin.payloadOffset) {
                    return null;                // 记录表提前结束
                }
                Rec r = new Rec();
                r.type = i32(b, off);
                r.att = i32(b, off + 4);
                r.index = i32(b, off + 8);
                r.len = u16(b, off + 12);
                r.id = u16(b, off + 14);
                r.frameId = u16(b, off + 16);
                if (r.len < HEAD || off + r.len > bin.payloadOffset) {
                    return null;
                }
                body(b, bin, r, off + HEAD);
                bin.recs.add(r);
                off += r.len;
            }
            if (off != bin.payloadOffset) {
                return null;                    // 记录表累计长度对不上二级头长度
            }
            scan(bin);
            return bin;
        } catch (Throwable t) {
            return null;
        }
    }

    /** X/Y 一对字段：同一段字节同时给出 i16（语义值）与 u16（原始值）。 */
    private static void xy(byte[] b, Rec r, int bo) {
        r.xU = u16(b, bo);
        r.x = i16(b, bo);
        r.yU = u16(b, bo + 2);
        r.y = i16(b, bo + 2);
    }

    /**
     * 容错解析的统计。**这是 {@link #parse} 与 {@link #parseLenient} 的分界线**：
     * {@code parse} 是「换表盘」流程的自检闸（结构不符就整盘不用），
     * {@code parseLenient} 是运行期渲染器的入口（**能画多少画多少，绝不整盘放弃**）。
     */
    static final class Log {
        public int skippedRecord;       // 记录表里因长度/结构不符跳过的条数
        public int unknownType;         // **类型本身认不出**的记录条数（字段一个都没解）
        public int untrustedType;       // 布局已解、语义未确证的条数（5/6/7/11/14）
        public int badChunk;            // 数据段里读不动的图像块
        public int crcFail;             // 图像块 CRC 校验失败（仍按像素画，但记一笔）
        public int bodyFail;            // 体解析抛异常（已跳过该条）
        public final StringBuilder msg = new StringBuilder();

        void add(String s) {
            if (msg.length() > 0) {
                msg.append("; ");
            }
            msg.append(s);
        }

        public String text() {
            StringBuilder b = new StringBuilder();
            if (skippedRecord > 0) {
                b.append("跳过 ").append(skippedRecord).append(" 条长度不符记录; ");
            }
            if (unknownType > 0) {
                b.append("跳过 ").append(unknownType).append(" 条未知类型; ");
            }
            if (untrustedType > 0) {
                b.append(untrustedType).append(" 条布局已解/语义未确证类型(5/6/7/11/14); ");
            }
            if (bodyFail > 0) {
                b.append("跳过 ").append(bodyFail).append(" 条体解析失败; ");
            }
            if (badChunk > 0) {
                b.append("跳过 ").append(badChunk).append(" 个非法图像块; ");
            }
            if (crcFail > 0) {
                b.append(crcFail).append(" 个图像块 CRC 不符; ");
            }
            if (msg.length() > 0) {
                b.append(msg);
            }
            return b.toString();
        }
    }

    /**
     * **容错解析**：运行期渲染器专用入口。与 {@link #parse} 的差别只有一条——
     * **不整盘放弃**：
     * <ul>
     *   <li>文件长 ≠ 24 + 记录表长 + 数据段长 ⇒ 把数据段截到最后一条能读的块，记日志继续；</li>
     *   <li>某条记录的 {@code mLength} 非法/越界 ⇒ *跳过该条*，从下一条能定位的地方继续；</li>
     *   <li>某条记录的体解析抛异常 ⇒ 记一笔，跳过该条；</li>
     *   <li>未知类型 ⇒ 记一笔，跳过该条（字段一个都不猜）；</li>
     *   <li>数据段图像块头非法 ⇒ 停止扫描（无法再定位下一个块），但**已扫到的块全部保留**。</li>
     * </ul>
     * 只有「连 24 B 全局头都读不到」或「记录表起点已在文件外」这两种情况返回 null
     * ——此时没有任何可画的依据，调用方应回退 plan.txt 路径。
     *
     * <p>{@link #parse} 一行都没改：它继续做「换表盘」流程的硬自检，plan.txt 的产出语义不变。</p>
     */
    static Bin parseLenient(byte[] b, Log log) {
        Log lg = log == null ? new Log() : log;
        try {
            if (b == null || b.length < HEAD) {
                lg.add("文件不足 24B");
                return null;
            }
            Bin bin = new Bin();
            bin.data = b;
            bin.magic = i32(b, 0);
            bin.widgets = i32(b, 4);
            bin.recordBytes = i32(b, 8);
            bin.payloadBytes = i32(b, 12);
            bin.dynFontNum = b[17] & 0xFF;
            if (bin.widgets <= 0 || bin.widgets > 4096) {
                lg.add("mWidgetNum=" + bin.widgets + " 不合理");
                return null;
            }
            if (bin.recordBytes < 0 || bin.payloadBytes < 0 || HEAD + bin.recordBytes > b.length) {
                lg.add("记录表长度 " + bin.recordBytes + " 超出文件");
                return null;
            }
            bin.payloadOffset = HEAD + bin.recordBytes;
            int want = bin.payloadOffset + bin.payloadBytes;
            if (want != b.length) {
                // 截断/多尾巴：按实际文件长收紧数据段（这是"故意损坏"最常见的一种）
                lg.add("24+记录表+" + bin.payloadBytes + "=" + want + " ≠ 文件长 " + b.length
                        + "，按实际长度处理");
                bin.payloadBytes = b.length - bin.payloadOffset;
                if (bin.payloadBytes < 0) {
                    bin.payloadBytes = 0;
                }
            }
            int off = HEAD;
            for (int i = 0; i < bin.widgets; i++) {
                if (off + HEAD > bin.payloadOffset) {
                    lg.add("记录表在第 " + i + " 条提前结束");
                    break;
                }
                Rec r = new Rec();
                r.type = i32(b, off);
                r.att = i32(b, off + 4);
                r.index = i32(b, off + 8);
                r.len = u16(b, off + 12);
                r.id = u16(b, off + 14);
                r.frameId = u16(b, off + 16);
                if (r.len < HEAD || off + r.len > bin.payloadOffset) {
                    // 长度字段坏了：无法定位下一条（mLength 是唯一的跳跃依据）⇒ 停在这里，
                    // 已解析的条目全部保留。这是"跳过该条并继续"能走到的极限。
                    lg.skippedRecord++;
                    lg.add("第 " + i + " 条 mLength=" + r.len + " @off=" + off + " 无法定位下一条");
                    break;
                }
                try {
                    body(b, bin, r, off + HEAD);
                    bin.recs.add(r);
                } catch (Throwable t) {
                    lg.bodyFail++;
                }
                off += r.len;
            }
            scanLenient(bin, lg);
            for (int i = 0; i < bin.recs.size(); i++) {
                Rec r = bin.recs.get(i);
                if (!r.known) {
                    if (layoutParsed(r.type)) {
                        lg.untrustedType++;         // 布局已解，只是语义未确证：**不算"未知"**
                    } else {
                        lg.unknownType++;
                    }
                }
            }
            return bin;
        } catch (Throwable t) {
            lg.add("解析异常：" + t);
            return null;
        }
    }

    /**
     * 这个类型的**体布局**是否已被解析（{@link #body} 里有 case）。
     *
     * <p>{@code Rec.known} 为 false 记录的是"语义未确证"，其中 5/6/7/11/14 的布局是确证的
     * （字段都填好了，运行期渲染器会真正用到），日志里必须与"类型完全认不出"分开报——
     * 否则一张正常的指针盘会被告知"跳过 4 条未知类型"，而它其实一条都没跳过。</p>
     */
    static boolean layoutParsed(int type) {
        switch (type) {
            case T_STATIC:
            case T_ROTATION:
            case T_INDICATOR:
            case T_TEXTBOX:
            case T_RING:
            case T_BAR:
            case T_BG:
            case T_TIMETEMPLATE:
            case T_COMPLICATION:
            case T_GROUPTEXT:
            case T_UNKNOWN14:
            case T_JUMP:
                return true;
            default:
                return false;
        }
    }

    /** 数据段顺扫（容错版）：头非法的块停扫并计数，但不丢弃已扫到的块。 */
    private static void scanLenient(Bin bin, Log lg) {
        int p = bin.payloadOffset;
        int end = bin.payloadOffset + bin.payloadBytes;
        int guard = 0;
        while (p < end && guard++ < 100000) {
            Img im = chunkAt(bin, p);
            if (im == null) {
                lg.badChunk++;
                lg.add("数据段 @" + (p - bin.payloadOffset) + " 块头非法，停止扫描");
                break;
            }
            bin.imgs.add(im);
            if (!crcOk(bin, im)) {
                lg.crcFail++;
            }
            p += im.total();
        }
    }

    /**
     * 图像块尾 4 B 的 CRC32 是否与栅格前 {@code min(8192, len)} 字节相符。
     *
     * <p>依据：{@code WatchFaceResourceImage$Builder.toBytes()} 把 CRC 写在块尾，且只覆盖栅格
     * 前 min(8192,len) 字节（规格 §1.3 的 `_crctest.py` 实测：preview.bin 的
     * {@code 0xB657DB65} 只在"12 B 头 + 尾 CRC"模型下命中）。</p>
     *
     * <p>失败**不抛异常也不改解析结果**：调用方（运行期渲染器）自己决定要不要画这一块。</p>
     */
    static boolean crcOk(Bin bin, Img im) {
        try {
            byte[] r = bin.raster(im);
            if (r == null) {
                return false;
            }
            int n = Math.min(8192, r.length);
            java.util.zip.CRC32 c = new java.util.zip.CRC32();
            c.update(r, 0, n);
            int stored = i32(bin.data, im.abs + 12 + im.size - 4);
            return (int) c.getValue() == stored;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 把一条记录登记为「未确证类型」。
     *
     * <p>5/6/7/11/14 的**体布局**都已确证（所以 {@link #body} 里解析了它们的字段），但**语义**
     * 仍是「推测-强」或「未确证」；而 {@code unknown} 这条注释通道一直是按这 5 类写的，
     * 并会落进 plan.txt。**为了 plan.txt 与改动前逐字节相同**（换表盘流程的输出不许变），
     * 这 5 类继续计入 unknown，同时把字段留给运行期渲染器用。</p>
     */
    private static void markUnknown(Bin bin, Rec r) {
        r.known = false;
        bin.unknown.add(Integer.valueOf(r.type));
    }

    /** 只填已确证类型的体字段；未确证的类型一律不猜语义。 */
    private static void body(byte[] b, Bin bin, Rec r, int bo) {
        int bl = r.len - HEAD;
        switch (r.type) {
            case T_STATIC:
                if (bl >= 16) {
                    xy(b, r, bo);
                    r.alignStyle = u16(b, bo + 4);
                    r.alignWidget = u16(b, bo + 6);
                    r.picOffsets = new int[]{i32(b, bo + 8)};
                    r.count = 1;
                }
                break;
            case T_ROTATION:
                if (bl >= 20) {
                    xy(b, r, bo);
                    r.alignStyle = u16(b, bo + 4);
                    r.alignWidget = u16(b, bo + 6);
                    // 官方 addHandBitmap 的写入顺序：Rx Ry StartAngle EndAngle 都在 +8..+15
                    r.rx = u16(b, bo + 8);
                    r.ry = u16(b, bo + 10);
                    r.startAngle = u16(b, bo + 12);
                    r.endAngle = u16(b, bo + 14);
                    r.picOffsets = new int[]{i32(b, bo + 16)};
                    r.count = 1;
                }
                break;
            case T_INDICATOR:
                if (bl >= 12) {
                    xy(b, r, bo);
                    r.alignStyle = u16(b, bo + 4);
                    r.alignWidget = u16(b, bo + 6);
                    int n = i32(b, bo + 8);
                    if (n >= 0 && n <= 256 && 12 + 4 * n <= bl) {
                        r.count = n;
                        r.picOffsets = new int[n];
                        for (int k = 0; k < n; k++) {
                            r.picOffsets[k] = i32(b, bo + 12 + 4 * k);
                        }
                    }
                }
                break;
            case T_BG:
                if (bl >= 12) {
                    xy(b, r, bo);
                    r.w = u16(b, bo + 4);
                    r.h = u16(b, bo + 6);
                    r.alignStyle = u16(b, bo + 8);
                    r.alignWidget = u16(b, bo + 10);
                }
                break;
            case T_TIMETEMPLATE:
                // 体 = u32 模板索引 + u32 颜色（官方 addTimeTemplate：mLength=32 / 体 8 B）。
                // 只有"用哪套内建时间模板 + 什么颜色"，**没有坐标**——坐标在引擎的 dimens 里。
                if (bl >= 8) {
                    r.tmplIndex = i32(b, bo);
                    r.tmplColor = i32(b, bo + 4);
                }
                break;
            case T_GROUPTEXT:
                // 体 = u16 x,y,w,h + u16 alignStyle,alignWidget + 12B×n 子框
                //     + u32 lanMask + u32 fontColor + u16 rotation + u8 fontSize, modeMask, fontSpace + 3B 保留
                // 官方 GroupTextBoxNum.toBytes()：**24 + Area(8+4) + 12n + trailer(16)**，
                // 所以 n = (bodyLen − 12 − 16) / 12。旧代码写的 (bl − 28) / 12 数值恰好相同
                // （12 + 16 == 28），但那是巧合推导，下面按官方结构写。
                if (bl >= 28) {
                    xy(b, r, bo);
                    r.w = u16(b, bo + 4);
                    r.h = u16(b, bo + 6);
                    r.alignStyle = u16(b, bo + 8);
                    r.alignWidget = u16(b, bo + 10);
                    int rest = bl - 12 - 16;            // 子框区字节数
                    int n = rest / 12;                  // 子文本框个数
                    if (rest % 12 != 0) {
                        n = -1;                         // 结构对不上：不猜，按「没有子框」处理
                    }
                    r.count = n;
                    if (n > 0) {
                        r.tAtt = new int[n];
                        r.tIndex0 = new int[n];
                        r.tIndex1 = new int[n];
                        r.tIndex = new int[n];
                        r.tDigitEn = new int[n];
                        r.tFontDigit = new int[n];
                        for (int k = 0; k < n; k++) {
                            int o = bo + 12 + 12 * k;
                            r.tAtt[k] = u16(b, o);
                            r.tIndex0[k] = u16(b, o + 2);
                            r.tIndex1[k] = u16(b, o + 4);
                            r.tIndex[k] = u16(b, o + 6);
                            r.tDigitEn[k] = b[o + 8] & 0xFF;
                            r.tFontDigit[k] = b[o + 9] & 0xFF;
                        }
                        int o = bo + 12 + 12 * n;
                        r.tLanMask = i32(b, o);
                        r.tFontColor = i32(b, o + 4);
                        r.tRotation = u16(b, o + 8);
                        r.tFontSize = b[o + 10] & 0xFF;
                        r.tModeMask = b[o + 11] & 0xFF;
                        r.tFontSpace = b[o + 12] & 0xFF;
                    }
                }
                break;
            case T_JUMP:
                if (bl >= 16) {
                    xy(b, r, bo);
                    r.w = u16(b, bo + 4);
                    r.h = u16(b, bo + 6);
                    r.count = i32(b, bo + 8);   // jumpId
                }
                break;
            case T_TEXTBOX:
                // 布局【已确证】WatchFaceResourceStyle$WidgetTextBox.toBytes()，
                // 见 verify/STYLE0_FORMAT.md §3.8（103/103 条体长 32）。
                if (bl >= 32) {
                    xy(b, r, bo);
                    r.w = u16(b, bo + 4);
                    r.h = u16(b, bo + 6);
                    r.alignStyle = u16(b, bo + 8);
                    r.alignWidget = u16(b, bo + 10);
                    Rec.T5 t = new Rec.T5();
                    t.color = i32(b, bo + 12);
                    t.size = b[bo + 16] & 0xFF;
                    t.fontAlign = b[bo + 17] & 0xFF;
                    t.fontDigit = b[bo + 18] & 0xFF;
                    t.fontIndicate = b[bo + 19] & 0xFF;
                    t.fontIndex = u16(b, bo + 20);
                    t.fontStyle = b[bo + 22] & 0xFF;
                    t.fontBold = b[bo + 23] & 0xFF;
                    t.rotation = u16(b, bo + 24);
                    r.t5 = t;
                }
                markUnknown(bin, r);
                break;
            case T_RING:
                // 布局【已确证·实测 + 官方预览外接框 0 px 误差】，语义【推测-强】
                // 见 verify/STYLE0_FORMAT.md §3.10。
                if (bl >= 52) {
                    xy(b, r, bo);
                    r.w = u16(b, bo + 4);
                    r.h = u16(b, bo + 6);
                    r.alignStyle = u16(b, bo + 8);
                    r.alignWidget = u16(b, bo + 10);
                    Rec.Ring g = new Rec.Ring();
                    g.start = u16(b, bo + 16);
                    g.end = u16(b, bo + 18);
                    g.track = i32(b, bo + 20);
                    g.prog = i32(b, bo + 28);
                    g.stroke = b[bo + 44] & 0xFF;
                    r.ring = g;
                }
                markUnknown(bin, r);
                break;
            case T_BAR:
                // 布局【已确证·实测 + IoU 0.955~0.975】，语义【推测-强】
                // 见 verify/STYLE0_FORMAT.md §3.11。
                if (bl >= 28) {
                    xy(b, r, bo);
                    Rec.Bar s = new Rec.Bar();
                    s.x2 = u16(b, bo + 4);
                    s.y2 = u16(b, bo + 6);
                    s.track = i32(b, bo + 8);
                    s.prog = i32(b, bo + 16);
                    s.stroke = b[bo + 24] & 0xFF;
                    r.bar = s;
                }
                markUnknown(bin, r);
                break;
            case T_COMPLICATION:
                // 复杂功能槽位：只是"这个位置有个小功能"的声明（帧号 100 同族），
                // 具体图标由表盘引擎自己画 —— 见 style_type56711_14.md §7。
                if (bl >= 12) {
                    xy(b, r, bo);
                }
                markUnknown(bin, r);
                break;
            case T_UNKNOWN14:
                // 体 20 B，**未确证**：不含图像引用、无可见文字/颜色字段，
                // 大概率是引擎内部数据（见 style_type56711_14.md §5）。
                markUnknown(bin, r);
                break;
            default:
                r.known = false;
                bin.unknown.add(Integer.valueOf(r.type));
                break;
        }
    }

    /** 数据段顺扫：一条块接一条块，直到扫不动为止。 */
    private static void scan(Bin bin) {
        int p = bin.payloadOffset;
        int end = bin.payloadOffset + bin.payloadBytes;
        int guard = 0;
        while (p < end && guard++ < 100000) {
            Img im = chunkAt(bin, p);
            if (im == null) {
                break;
            }
            bin.imgs.add(im);
            p += im.total();
        }
    }

    /** 读一个图像块头；非法返回 null（判定条件与 verify/style_decode.ps1 的 Read-ImageChunk 一致）。 */
    private static Img chunkAt(Bin bin, int off) {
        byte[] b = bin.data;
        if (b == null || off < 0 || off + 16 > b.length) {
            return null;
        }
        int w = u16(b, off);
        int h = u16(b, off + 2);
        int size = i32(b, off + 8);
        if (w <= 0 || h <= 0 || w > 4096 || h > 4096 || size < 4) {
            return null;
        }
        if (off + 12 + size > b.length) {
            return null;
        }
        Img im = new Img();
        im.abs = off;
        im.rel = off - bin.payloadOffset;
        im.w = w;
        im.h = h;
        im.fmt = u16(b, off + 4);
        im.size = size;
        return im;
    }

    // ======================= 从 APK 取 =======================

    /**
     * 取某个素材族（rank 0 = 476x402，rank 1 = 430x372）下的全部 style*.bin，按编号升序。
     * 读不到 / 解析失败的文件直接跳过；永远不抛异常、永远不返回 null；别的 rank 一律返回空。
     */
    static List<Bin> load(ZipFile z, int rank) {
        if (rank != 0 && rank != 1) {
            return new ArrayList<Bin>();            // 这两个目录之外的素材族没有已确证的表盘资源
        }
        return byDir(z, rank == 0 ? DIR0 : DIR1);
    }

    /** 全部 assets/mcu-&lt;H&gt;x&lt;W&gt;/style*.bin（含 496x378 这类 FacePlan 不用的分辨率）；离线比对用。 */
    static List<Bin> loadAll(ZipFile z) {
        return byDir(z, null);
    }

    /**
     * 运行期渲染器入口：取 rank 桶里的 {@code style0.bin}，**容错解析**。
     *
     * <p>只认 {@code style0.bin}，不是「按编号取第一个」：官方产物里 style0 是主样式，
     * style1..N 是同一表盘的其它样式变体（{@code setting.bin} 决定用哪一套）。
     * 本机不解析 setting.bin 的语义（规格 §8 明确"未确证"），所以固定取 style0。</p>
     */
    static Bin loadStyle0Lenient(ZipFile z, int rank, Log log) {
        if (z == null || (rank != 0 && rank != 1)) {
            return null;
        }
        String path = (rank == 0 ? DIR0 : DIR1) + "style0.bin";
        byte[] b = read(z, path);
        if (b == null) {
            return null;
        }
        Bin bin = parseLenient(b, log);
        if (bin != null) {
            bin.path = path;
        }
        return bin;
    }

    private static List<Bin> byDir(ZipFile z, String dir) {
        List<Bin> out = new ArrayList<Bin>();
        try {
            if (z == null) {
                return out;
            }
            List<String> paths = new ArrayList<String>();
            Enumeration<? extends ZipEntry> en = z.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                if (e.isDirectory() || e.getSize() <= 0) {
                    continue;
                }
                String n = e.getName();
                if (isStyle(n, dir)) {
                    paths.add(n);
                }
            }
            sortByIndex(paths);
            for (int i = 0; i < paths.size(); i++) {
                byte[] b = read(z, paths.get(i));
                if (b == null) {
                    continue;
                }
                Bin bin = parse(b);
                if (bin == null) {
                    continue;
                }
                bin.path = paths.get(i);
                out.add(bin);
            }
        } catch (Throwable t) {
            // 解析不了就当没有 style：调用方走老路径
        }
        return out;
    }

    /** 路径是不是给定目录下的 styleN.bin；dir == null 时匹配任意 assets/mcu-&lt;H&gt;x&lt;W&gt;/。 */
    private static boolean isStyle(String n, String dir) {
        String d = dir;
        if (d != null) {
            if (!n.startsWith(d)) {
                return false;
            }
        } else {
            if (!n.startsWith("assets/mcu-")) {
                return false;
            }
            int slash = n.indexOf('/', "assets/mcu-".length());
            if (slash < 0) {
                return false;
            }
            d = n.substring(0, slash + 1);
        }
        return n.endsWith(".bin") && n.indexOf('/', d.length()) < 0 && n.lastIndexOf("style") >= d.length();
    }

    /** style0 / style1 / style2 … 按编号排（不是字符串序，防 style10 排到 style2 前面）。 */
    private static void sortByIndex(List<String> paths) {
        for (int i = 1; i < paths.size(); i++) {
            String v = paths.get(i);
            int j = i - 1;
            while (j >= 0 && indexOf(paths.get(j)) > indexOf(v)) {
                paths.set(j + 1, paths.get(j));
                j--;
            }
            paths.set(j + 1, v);
        }
    }

    private static int indexOf(String path) {
        int i = path.lastIndexOf("style");
        if (i < 0) {
            return Integer.MAX_VALUE;
        }
        int v = 0;
        boolean any = false;
        for (i += 5; i < path.length(); i++) {
            char c = path.charAt(i);
            if (c < '0' || c > '9') {
                break;
            }
            v = v * 10 + (c - '0');
            any = true;
        }
        return any ? v : Integer.MAX_VALUE;
    }

    private static byte[] read(ZipFile z, String path) {
        InputStream in = null;
        try {
            ZipEntry e = z.getEntry(path);
            if (e == null) {
                return null;
            }
            in = z.getInputStream(e);
            ByteArrayOutputStream o = new ByteArrayOutputStream(Math.max(1024, (int) e.getSize()));
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) {
                o.write(buf, 0, n);
            }
            return o.toByteArray();
        } catch (Throwable t) {
            return null;
        } finally {
            try {
                if (in != null) {
                    in.close();
                }
            } catch (Throwable ignored) {
            }
        }
    }
}
