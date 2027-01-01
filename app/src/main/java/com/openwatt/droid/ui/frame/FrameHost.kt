package com.openwatt.droid.ui.frame

/** What a page may ask of the frame round it. The activity that holds the frame answers. */
interface FrameHost {
    /** Offer the way back from something the page has opened, naming where it leads. Null takes the offer away. */
    fun setBack(label: String?)
}
