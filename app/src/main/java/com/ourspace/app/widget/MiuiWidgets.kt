package com.ourspace.app.widget

/**
 * 小米 HyperOS「澎湃小部件」的三个尺寸（AndroidManifest 里各注册一个 receiver）。
 * 小米桌面给这类小部件的是固定格子（2×2 / 4×2 / 4×4），不会下发 OPTION_APPWIDGET_MIN_WIDTH，
 * 所以这里直接固定布局，不靠系统算尺寸。
 */
class MiuiWidget2x2 : OurSpaceWidgetProvider() {
    override fun forcedSize(): String = "small"
}

class MiuiWidget4x2 : OurSpaceWidgetProvider() {
    override fun forcedSize(): String = "medium"
}

class MiuiWidget4x4 : OurSpaceWidgetProvider() {
    override fun forcedSize(): String = "large"
}
