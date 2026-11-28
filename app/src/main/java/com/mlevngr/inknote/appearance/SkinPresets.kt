package com.mlevngr.inknote.appearance

/** Ready-made skins to start editing from; every preset passes [SkinContrast]. */
object SkinPresets {
    private fun skin(name: String, light: List<String>, dark: List<String>) =
        Skin(name, SkinPalette.fromHex(light), SkinPalette.fromHex(dark))

    val WarmPaper = skin(
        "暖纸",
        listOf(
            "#FFF8EC", "#F0E7D8", "#332F2A", "#746C60", "#816442", "#D4C4AB", "#A33D3D",
            "#7D4F2C", "#6252A0", "#246E73", "#996023", "#9D3D54", "#466D3E"
        ),
        listOf(
            "#201E1B", "#2D2924", "#E7DFD2", "#B6AA98", "#D5B68B", "#51483B", "#EE9D95",
            "#E6BA88", "#C3AFE5", "#8FCBC9", "#E0BC79", "#E0A1AE", "#B1CD9E"
        )
    )

    val SoftGreen = skin(
        "护眼绿",
        listOf(
            "#EEF5E9", "#E1ECDA", "#1F2A1E", "#526050", "#2B6E45", "#C3D3BA", "#A8322D",
            "#2B6539", "#3A5A88", "#6F5219", "#853A5A", "#2A6561", "#55562A"
        ),
        listOf(
            "#121812", "#1B231B", "#DDE8D8", "#A3B39E", "#7FCB9A", "#3A4A38", "#F2A39C",
            "#8FD3A2", "#9DB8E8", "#E3C07A", "#E6A3C0", "#86CFC9", "#C8CB86"
        )
    )

    /** Pure black and white without tinted headings, for e-ink screens and maximum legibility. */
    val HighContrast = skin(
        "墨水屏高对比",
        listOf(
            "#FFFFFF", "#FFFFFF", "#000000", "#333333", "#000000", "#000000", "#000000",
            "#000000", "#000000", "#000000", "#000000", "#000000", "#000000"
        ),
        listOf(
            "#000000", "#000000", "#FFFFFF", "#CCCCCC", "#FFFFFF", "#FFFFFF", "#FFFFFF",
            "#FFFFFF", "#FFFFFF", "#FFFFFF", "#FFFFFF", "#FFFFFF", "#FFFFFF"
        )
    )

    val DeepSea = skin(
        "深海蓝",
        listOf(
            "#F4F7FB", "#E7EEF7", "#14202E", "#4D5D70", "#1F5FA8", "#C9D5E3", "#B3261E",
            "#1F5FA8", "#6A3FA0", "#0F6B64", "#965506", "#B0235A", "#3F6212"
        ),
        listOf(
            "#0B1220", "#131C2E", "#E2E8F0", "#94A3B8", "#7FB2F0", "#2A3650", "#FCA5A5",
            "#7FB2F0", "#C4A7F5", "#5EEAD4", "#FCD38D", "#F9A8C9", "#BEF264"
        )
    )

    val all: List<Skin> = listOf(Skin.Default, WarmPaper, SoftGreen, HighContrast, DeepSea)
}
