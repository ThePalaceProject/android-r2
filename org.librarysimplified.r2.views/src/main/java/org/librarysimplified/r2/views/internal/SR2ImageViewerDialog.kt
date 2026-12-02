package org.librarysimplified.r2.views.internal

import android.content.Context
import android.view.LayoutInflater
import android.view.ViewGroup
import android.webkit.WebView
import org.librarysimplified.r2.views.R
import org.librarysimplified.r2.views.SR2ReaderModel

/**
 * A fullscreen overlay containing a zoom-capable view of a single image.
 *
 * The reader's paginated WebView is not modified; the image is shown in a fresh WebView configured
 * by the controller in viewer mode.
 *
 * The viewer renders the image inside a minimal HTML wrapper loaded by the fresh WebView. Loading
 * the raw asset as a top-level document renders blank in the WebView, so the asset is embedded
 * here via <img>, which renders for both raster and SVG assets.
 */
internal class SR2ImageViewerDialog private constructor(
  private val host: ViewGroup,
  private val view: android.view.View,
  private val onDismiss: () -> Unit,
) {
  companion object {
    private const val WRAPPER_HTML =
      """
<!doctype html>
<html>
<head>
<meta charset="utf-8"/>
<meta name="viewport" content="width=device-width, initial-scale=1.0, minimum-scale=1.0, maximum-scale=5.0, user-scalable=yes"/>
<style>
html, body { height: 100%; margin: 0; padding: 0; background: #fff; overflow: hidden; }
img { display: block; width: 100%; height: 100%; object-fit: contain; }
</style>
</head>
<body><img src="__IMAGE_URL__" alt=""/></body>
</html>
"""

    private fun htmlEscape(value: String): String =
      value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&#39;")

    fun create(
      context: Context,
      imageUrl: String,
      host: ViewGroup,
      onDismiss: () -> Unit,
    ): SR2ImageViewerDialog {
      val view =
        LayoutInflater.from(context).inflate(R.layout.sr2_image_viewer, host, false)
      val marginLayoutParams =
        androidx.constraintlayout.widget.ConstraintLayout.LayoutParams(
          ViewGroup.LayoutParams.MATCH_PARENT,
          ViewGroup.LayoutParams.MATCH_PARENT,
        )
      marginLayoutParams.bottomMargin = -host.paddingBottom
      view.layoutParams = marginLayoutParams
      host.addView(view)

      val viewer = SR2ImageViewerDialog(host, view, onDismiss)

      val webView = view.findViewById<WebView>(R.id.sr2ImageViewerWebView)
      webView.contentDescription = context.getString(R.string.accessibilityImageViewerImage)
      val close = view.findViewById<android.view.View>(R.id.sr2ImageViewerClose)

      close.setOnClickListener {
        close.postDelayed({ viewer.dismiss() }, 250L)
      }

      val controller = SR2ReaderModel.controllerNow()
      if (controller != null) {
        controller.viewerConnect(webView)
      }

      webView.loadDataWithBaseURL(
        imageUrl,
        WRAPPER_HTML.replace("__IMAGE_URL__", htmlEscape(imageUrl)),
        "text/html",
        "utf-8",
        null,
      )

      return viewer
    }
  }

  private var dismissed = false

  val isOpen: Boolean
    get() = !this.dismissed

  fun dismiss() {
    if (this.dismissed) return
    this.dismissed = true
    val webView =
      this.view.findViewById<WebView>(R.id.sr2ImageViewerWebView)
    webView.destroy()
    this.host.removeView(this.view)
    this.onDismiss()
  }
}
