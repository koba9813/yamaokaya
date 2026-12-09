package win.haya.doko

/**
 * 店名のルール。
 *
 * チェーン店は必ず「チェーン名 支店名」の形で扱う（例: 山岡家 名古屋宝神店）。
 * 同梱データは OpenStreetMap 由来で「山岡家名古屋宝神店」のように区切りが無いことがあるため、
 * 読み込むときにここで整える。データ側の補完は `tools/normalize_chain_names.py` が行う。
 */
object ShopNames {

    /** チェーン名と支店名の区切り。 */
    const val SEPARATOR = " "

    /** 全角スペース・連続する空白を 1 つの区切りにまとめる。 */
    private val SPACES = Regex("""[\s　]+""")

    /** 店名に含まれる既知のチェーン名。長い名前から照合する。 */
    fun chainIn(shopName: String): String? {
        val name = shopName.trim()
        return KNOWN_CHAINS.firstOrNull { name.contains(it) }
    }

    /**
     * チェーン店の支店名（「チェーン名 支店名」の支店名の部分）。
     * チェーン店でない、または支店名が無ければ null。
     */
    fun branchOf(shopName: String): String? {
        val chain = chainIn(shopName) ?: return null
        val rest = shopName.trim().substringAfter(chain).trim()
        if (rest.isEmpty() || rest == "店" || !rest.endsWith("店")) return null
        return rest.removeSuffix("店").trim().takeIf { it.isNotEmpty() }
    }

    /** 「チェーン名 支店名」の形になっているか（チェーン店でなければ常に true）。 */
    fun hasBranch(shopName: String): Boolean =
        chainIn(shopName) == null || branchOf(shopName) != null

    /**
     * データ中の店名を「チェーン名 支店名」の形に整える。
     *
     * - 全角スペースや連続する空白は 1 つの半角スペースにまとめる
     * - チェーン名の直後に支店名が続く場合は区切りを入れる（`山岡家名古屋宝神店` → `山岡家 名古屋宝神店`）
     *
     * 支店名が無いチェーン店（データ側で補完できなかったもの）や、
     * 「山岡家らーめん」のように支店名と判断できない語が続く場合は、店名を変えずに返す。
     */
    fun normalize(shopName: String): String {
        val squashed = shopName.trim().replace(SPACES, SEPARATOR)
        val chain = chainIn(squashed) ?: return squashed
        val rest = squashed.substringAfter(chain).trim()
        if (rest.isEmpty() || !rest.endsWith("店") || rest == "店") return squashed
        return squashed.substringBeforeLast(rest).trimEnd() + SEPARATOR + rest
    }
}
