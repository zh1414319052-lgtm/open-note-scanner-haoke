package com.todobom.opennotescanner

import android.app.Activity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.viewpager.widget.PagerAdapter
import coil.load
import com.ortiz.touchview.TouchImageView
import com.todobom.opennotescanner.helpers.ScanItem
import com.todobom.opennotescanner.helpers.Utils

class FullScreenImageAdapter(
    private val activity: Activity,
    private val items: ArrayList<ScanItem>
) : PagerAdapter() {

    private val maxDim: Int = Utils.maxTextureSize.coerceAtMost(2048)

    override fun getCount(): Int = items.size

    override fun isViewFromObject(view: View, obj: Any): Boolean = view === obj

    override fun instantiateItem(container: ViewGroup, position: Int): Any {
        val viewLayout = LayoutInflater.from(activity)
            .inflate(R.layout.layout_fullscreen_image, container, false)
        val imgDisplay = viewLayout.findViewById<TouchImageView>(R.id.imgDisplay)
        val item = items[position]
        val cacheKey = "${item.uri}_${item.dateModifiedSeconds}_${item.sizeBytes}_full"
        imgDisplay.load(item.uri) {
            size(maxDim, maxDim)
            memoryCacheKey(cacheKey)
            crossfade(120)
        }
        container.addView(viewLayout)
        return viewLayout
    }

    fun getItem(position: Int): ScanItem = items[position]

    override fun destroyItem(container: ViewGroup, position: Int, obj: Any) {
        container.removeView(obj as View)
    }

    override fun getItemPosition(obj: Any): Int = POSITION_NONE
}
