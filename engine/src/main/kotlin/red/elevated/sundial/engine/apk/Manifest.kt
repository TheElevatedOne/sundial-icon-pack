package red.elevated.sundial.engine.apk

import red.elevated.sundial.engine.PackInfo

/**
 * AndroidManifest.xml of the pack. It has no code: its one activity is an empty one of Android, which
 * is never opened. Start screens only look for it to find icon packs.
 */
internal fun manifest(info: PackInfo, icon: Int): ByteArray {
    val xml = BinaryXml(ATTRIBUTES, utf16 = true) // As Google's tools do it for this file
    xml.open("manifest").set(Attribute.VERSION_CODE, Value.int(info.versionCode)).set(Attribute.VERSION_NAME, info.versionName)
        .set("package", info.packageName)
    xml.open("uses-sdk").set(Attribute.MIN_SDK_VERSION, Value.int(info.minSdk))
        .set(Attribute.TARGET_SDK_VERSION, Value.int(info.targetSdk)).close()
    xml.open("application").set(Attribute.LABEL, info.label).set(Attribute.ICON, Value.reference(icon))
        .set(Attribute.HAS_CODE, Value.boolean(false)).set(Attribute.ALLOW_BACKUP, Value.boolean(false))
    xml.open("activity").set(Attribute.NAME, "android.app.Activity").set(Attribute.EXPORTED, Value.boolean(true))
        .set(Attribute.LABEL, info.label)
    for ((actions, categories) in LAUNCHERS) {
        xml.open("intent-filter")
        for (action in actions) xml.open("action").set(Attribute.NAME, action).close()
        for (category in categories) xml.open("category").set(Attribute.NAME, category).close()
        xml.close()
    }
    return xml.close().close().close().build()
}

private val ATTRIBUTES = listOf(
    Attribute.LABEL, Attribute.ICON, Attribute.NAME, Attribute.HAS_CODE, Attribute.EXPORTED, Attribute.MIN_SDK_VERSION,
    Attribute.VERSION_CODE, Attribute.VERSION_NAME, Attribute.TARGET_SDK_VERSION, Attribute.ALLOW_BACKUP,
)

private const val MAIN = "android.intent.action.MAIN"
private const val DEFAULT = "android.intent.category.DEFAULT"

/**
 * By which start screens recognize an icon pack: actions and categories, as in the app's own
 * manifest. Left out are the filters for apps that open the pack to let the user pick an icon or a
 * picture there (ADW's ACTION_PICK_ICON, CUSTOM_ICON_PICKER, PICK_ICON, GET_CONTENT), because this pack
 * cannot be opened. Such start screens then show the list from drawable.xml themselves.
 */
private val LAUNCHERS: List<Pair<List<String>, List<String>>> = listOf(
    // ADW, and many others that look for its packs
    listOf("org.adw.launcher.THEMES") to listOf(DEFAULT),
    // Apex
    listOf(MAIN) to listOf("com.anddoes.launcher.THEME"),
    // Atom
    listOf("com.dlto.atom.launcher.THEME") to listOf(DEFAULT),
    // GO
    listOf(MAIN, "com.gau.go.launcherex.theme") to listOf(DEFAULT),
    listOf(MAIN, "com.gau.go.launcherex.theme", "com.zeroteam.zerolauncher.theme") to listOf(DEFAULT),
    listOf(MAIN, "com.gau.go.launcherex.theme") to listOf("android.intent.category.THEME_SCENE", DEFAULT),
    // LauncherPro, Holo
    listOf(MAIN) to listOf("com.fede.launcher.THEME_ICONPACK"),
    // Next
    listOf("com.gtp.nextlauncher.theme") to listOf(DEFAULT),
    listOf("com.gtp.nextlauncher.MAIN") to listOf(DEFAULT),
    listOf("com.gtp.nextlauncher.trial.MAIN") to listOf(DEFAULT),
    // Nine
    listOf("com.gridappsinc.launcher.theme.apk_action") to listOf(DEFAULT),
    // Nova
    listOf(MAIN) to listOf("com.teslacoilsw.launcher.THEME"),
    listOf("com.novalauncher.THEME") to listOf(DEFAULT),
    // Lawnchair
    listOf("ch.deletescape.lawnchair.ICONPACK") to listOf(DEFAULT),
    // OnePlus and Projectivy have no other way to find a pack
    listOf("net.oneplus.launcher.icons.ACTION_PICK_ICON") to listOf(DEFAULT),
    listOf("com.spocky.projengmenu.icons.ACTION_PICK_ICON") to listOf(DEFAULT),
    // Smart Launcher
    listOf("ginlemon.smartlauncher.THEMES", "ginlemon.smartlauncher.BUBBLEICONS") to listOf(DEFAULT),
    // Solo
    listOf(MAIN, "home.solo.launcher.free.THEMES", "home.solo.launcher.free.ACTION_ICON") to emptyList(),
    // Sony
    listOf("com.sonymobile.home.ICON_PACK") to listOf(DEFAULT),
    // LG
    listOf(MAIN, "com.lge.launcher2.THEME") to listOf(DEFAULT),
    // TSF
    listOf(MAIN, "com.tsf.shell.themes") to listOf(DEFAULT),
    // Turbo
    listOf("com.phonemetra.turbo.launcher.THEMES") to listOf(DEFAULT),
    // Others
    listOf(MAIN, "org.adw.launcher.THEMES", "mobi.bbase.ahome.THEME", "com.rogro.GDE.THEME.1", "com.android.dxtop.launcher.THEME") to
        listOf("com.fede.launcher.THEME_ICONPACK", DEFAULT),
    listOf("cdproductions.crazyicons.TWO") to listOf(DEFAULT),
    // Theme Manager
    listOf("com.daeva112.manager.MAIN") to listOf("com.daeva112.manager.THEME"),
)
