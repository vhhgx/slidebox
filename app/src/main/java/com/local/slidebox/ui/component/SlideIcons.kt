package com.local.slidebox.ui.component

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/** The same 24-unit paths as the design, parsed once on first use. */
object SlideIcons {
    private fun glyph(name: String, lines: String, fill: String = "", width: Float = 1.8f) = lazy {
        val ink = SolidColor(Color.Black)
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            if (lines.isNotEmpty()) addPath(
                pathData = PathParser().parsePathString(lines).toNodes(),
                stroke = ink, strokeLineWidth = width, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round
            )
            if (fill.isNotEmpty()) addPath(pathData = PathParser().parsePathString(fill).toNodes(), fill = ink)
        }.build()
    }

    val Refresh by glyph("Refresh", "M20.5 12a8.5 8.5 0 1 1-2.5-6M20.5 4 20.5 9 15.5 9", "", 1.8f)
    val Next by glyph("Next", "M5 12L19 12M13.5 6.5 19 12 13.5 17.5", "", 2f)
    val Time by glyph("Time", "M3.5 12a8.5 8.5 0 1 0 17 0a8.5 8.5 0 1 0 -17 0ZM12 7.5 12 12 15 13.8", "", 1.8f)
    val Grid by glyph("Grid", "M5.5 4h3.5q1.5 0 1.5 1.5v3.5q0 1.5 -1.5 1.5h-3.5q-1.5 0 -1.5 -1.5v-3.5q0 -1.5 1.5 -1.5ZM15 4h3.5q1.5 0 1.5 1.5v3.5q0 1.5 -1.5 1.5h-3.5q-1.5 0 -1.5 -1.5v-3.5q0 -1.5 1.5 -1.5ZM5.5 13.5h3.5q1.5 0 1.5 1.5v3.5q0 1.5 -1.5 1.5h-3.5q-1.5 0 -1.5 -1.5v-3.5q0 -1.5 1.5 -1.5ZM15 13.5h3.5q1.5 0 1.5 1.5v3.5q0 1.5 -1.5 1.5h-3.5q-1.5 0 -1.5 -1.5v-3.5q0 -1.5 1.5 -1.5Z", "", 1.8f)
    val Photo by glyph("Photo", "M21 18.5a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V9a2 2 0 0 1 2-2h3l1.6-2.4a1 1 0 0 1 .8-.4h3.2a1 1 0 0 1 .8.4L16 7h3a2 2 0 0 1 2 2zM8.5 13.2a3.5 3.5 0 1 0 7 0a3.5 3.5 0 1 0 -7 0Z", "", 1.8f)
    val HomeOn by glyph("HomeOn", "", "M11.35 3.35a1 1 0 0 1 1.3 0l7.8 6.8a1 1 0 0 1-.65 1.75H18.5v7.1a1.5 1.5 0 0 1-1.5 1.5H7a1.5 1.5 0 0 1-1.5-1.5v-7.1H4.2a1 1 0 0 1-.65-1.75l7.8-6.8z", 1.8f)
    val Albums by glyph("Albums", "M8 4h10q2 0 2 2v9q0 2 -2 2h-10q-2 0 -2 -2v-9q0 -2 2 -2ZM3.5 8.5V18a2 2 0 0 0 2 2H16M7.5 15l3.2-3.2 2.2 2.2 2.6-2.8L18.5 15", "M9.3 8.5a1.2 1.2 0 1 0 2.4 0a1.2 1.2 0 1 0 -2.4 0Z", 1.8f)
    val Sync by glyph("Sync", "M20 12a8 8 0 0 0-13.8-5.5L4 8.5M4 4 4 8.5 8.5 8.5M4 12a8 8 0 0 0 13.8 5.5L20 15.5M15.5 15.5 20 15.5 20 20", "", 1.85f)
    val Settings by glyph("Settings", "M9 12a3 3 0 1 0 6 0a3 3 0 1 0 -6 0ZM19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 1 1-2.83 2.83l-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 1 1-4 0v-.09a1.65 1.65 0 0 0-1-1.51 1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 1 1-2.83-2.83l.06-.06a1.65 1.65 0 0 0 .33-1.82 1.65 1.65 0 0 0-1.51-1H3a2 2 0 1 1 0-4h.09a1.65 1.65 0 0 0 1.51-1 1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 1 1 2.83-2.83l.06.06a1.65 1.65 0 0 0 1.82.33h.08a1.65 1.65 0 0 0 1-1.51V3a2 2 0 1 1 4 0v.09a1.65 1.65 0 0 0 1 1.51 1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 1 1 2.83 2.83l-.06.06a1.65 1.65 0 0 0-.33 1.82v.08a1.65 1.65 0 0 0 1.51 1H21a2 2 0 1 1 0 4h-.09a1.65 1.65 0 0 0-1.51 1z", "", 1.8f)
    val Search by glyph("Search", "M4.5 11a6.5 6.5 0 1 0 13 0a6.5 6.5 0 1 0 -13 0ZM20 20L15.8 15.8", "", 1.8f)
    val Tick by glyph("Tick", "M19.5 6.5 9.5 16.5 4.5 11.5", "", 2.2f)
    val Cloud by glyph("Cloud", "M17.5 19H9a6 6 0 1 1 1.3-11.85A5.5 5.5 0 0 1 20.5 11a4 4 0 0 1-3 8zM12 12 12 16.5M9.8 14.2 12 12 14.2 14.2", "", 1.75f)
    val Home by glyph("Home", "M3.5 10.5L12 3.5l8.5 7M5.5 9.5V19a1.5 1.5 0 0 0 1.5 1.5h10A1.5 1.5 0 0 0 18.5 19V9.5", "", 1.8f)
    val AlbumsOn by glyph("AlbumsOn", "", "M19 4H8a2 2 0 0 0-2 2v9a2 2 0 0 0 2 2h11a2 2 0 0 0 2-2V6a2 2 0 0 0-2-2zm-8.5 3.2a1.3 1.3 0 1 1 0 2.6 1.3 1.3 0 0 1 0-2.6zM8.5 14.5l2.5-3.1 1.9 2.2 2.5-3.2 3.1 4.1h-10zM4 8.5H2.5V18a3 3 0 0 0 3 3h11.5v-1.8H5.5A1.5 1.5 0 0 1 4 17.7V8.5z", 1.8f)
    val List by glyph("List", "M8 6.5L20 6.5M8 12L20 12M8 17.5L20 17.5", "M3.5 6.5a1 1 0 1 0 2 0a1 1 0 1 0 -2 0ZM3.5 12a1 1 0 1 0 2 0a1 1 0 1 0 -2 0ZM3.5 17.5a1 1 0 1 0 2 0a1 1 0 1 0 -2 0Z", 1.8f)
    val Gallery by glyph("Gallery", "M6 4.5h12q2.5 0 2.5 2.5v10q0 2.5 -2.5 2.5h-12q-2.5 0 -2.5 -2.5v-10q0 -2.5 2.5 -2.5ZM7.2 9.5a1.3 1.3 0 1 0 2.6 0a1.3 1.3 0 1 0 -2.6 0ZM20.5 15.8l-4.6-4.6-3.8 3.8-2.3-2.3-5.8 5.8", "", 1.8f)
    val Ai by glyph("Ai", "M12 3l1.9 5.5L19.5 10.4l-5.6 1.9L12 17.8l-1.9-5.5-5.6-1.9 5.6-1.9L12 3zM18.5 15.5l.7 2 2 .7-2 .7-.7 2-.7-2-2-.7 2-.7.7-2z", "", 1.8f)
    val Chevron by glyph("Chevron", "M9.5 17.5 15 12 9.5 6.5", "", 1.9f)
    val Protection by glyph("Protection", "M12 3L5 5.8v5.5c0 4.6 3 8.8 7 10.2 4-1.4 7-5.6 7-10.2V5.8L12 3z", "", 1.8f)
    val Bin by glyph("Bin", "M3 6 5 6 21 6M19 6l-1 14a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2L5 6M10 11v6M14 11v6", "", 1.8f)
    val SettingsOn by glyph("SettingsOn", "", "M19.4 13a7.7 7.7 0 0 0 .1-1 7.7 7.7 0 0 0-.1-1l2.1-1.6a.5.5 0 0 0 .1-.6l-2-3.5a.5.5 0 0 0-.6-.2l-2.5 1a7.4 7.4 0 0 0-1.7-1l-.4-2.6a.5.5 0 0 0-.5-.4h-4a.5.5 0 0 0-.5.4l-.4 2.6a7.4 7.4 0 0 0-1.7 1l-2.5-1a.5.5 0 0 0-.6.2l-2 3.5a.5.5 0 0 0 .1.6L4.6 11a7.7 7.7 0 0 0-.1 1c0 .3 0 .7.1 1l-2.1 1.6a.5.5 0 0 0-.1.6l2 3.5a.5.5 0 0 0 .6.2l2.5-1c.5.4 1.1.7 1.7 1l.4 2.6a.5.5 0 0 0 .5.4h4a.5.5 0 0 0 .5-.4l.4-2.6c.6-.3 1.2-.6 1.7-1l2.5 1a.5.5 0 0 0 .6-.2l2-3.5a.5.5 0 0 0-.1-.6L19.4 13zM12 15.2a3.2 3.2 0 1 1 0-6.4 3.2 3.2 0 0 1 0 6.4z", 1.8f)
    val BackPhoto by glyph("BackPhoto", "M19 12L5 12M10.5 17.5 5 12 10.5 6.5", "", 2f)
    val Duplicate by glyph("Duplicate", "M11 9h7q2 0 2 2v7q0 2 -2 2h-7q-2 0 -2 -2v-7q0 -2 2 -2ZM5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1", "", 1.8f)
    val Plus by glyph("Plus", "M5 12h14M12 5v14")
    val Back by glyph("Back", "M20 12H4m7-7-7 7 7 7")
    val Right by glyph("Right", "m9 6 6 6-6 6")
    val Arrow by glyph("Arrow", "M4 12h16m-6-6 6 6-6 6")
    val Both by glyph("Both", "M3 7h17l-4-4M21 17H4l4 4")
    val Check by glyph("Check", "m5 12 4 4L19 6")
    val Ok by glyph("Ok", "M22 12a10 10 0 1 1-20 0 10 10 0 0 1 20 0ZM7.5 12l3 3 6-6")
    val Clock by glyph("Clock", "M22 12a10 10 0 1 1-20 0 10 10 0 0 1 20 0ZM12 6v6l4 2")
    val History by glyph("History", "M3 5v5h5M3.5 10a9 9 0 1 1 .7 6M12 7v5l3 2")
    val Trash by glyph("Trash", "M3 6h18M9 6V3h6v3M5 6l1 14q0 1 2 1h8q2 0 2-1l1-14M10 10v7m4-7v7")
    val Folder by glyph("Folder", "M3 6q0-2 2-2h4l3 3h7q2 0 2 2v9q0 2-2 2H5q-2 0-2-2Z")
    val FolderPlus by glyph("FolderPlus", "M3 6q0-2 2-2h4l3 3h7q2 0 2 2v9q0 2-2 2H5q-2 0-2-2ZM12 11v6m-3-3h6")
    val Archive by glyph("Archive", "M3 4h18v5H3zM5 9v11h14V9M10 13h4")
    val Camera by glyph("Camera", "M3 8q0-2 2-2h3l1.5-2h5L16 6h3q2 0 2 2v10q0 2-2 2H5q-2 0-2-2ZM16 12.8a4 4 0 1 1-8 0 4 4 0 0 1 8 0Z")
    val Spark by glyph("Spark", "M10 3Q10 12 2 13q8 1 8 9 1-8 8-9-7-1-8-10ZM18 2v7m-3.5-3.5h7")
    val Drive by glyph("Drive", "M4 3h16q1 0 1 1v6q0 1-1 1H4q-1 0-1-1V4q0-1 1-1ZM4 13h16q1 0 1 1v6q0 1-1 1H4q-1 0-1-1v-6q0-1 1-1ZM7 7h1m-1 10h1")
    val Wifi by glyph("Wifi", "M2 8q10-8 20 0M5 12q7-6 14 0M8 16q4-4 8 0M12 19v.5")
    val Tune by glyph("Tune", "M3 7h4m6 0h8M3 17h8m6 0h4M13 7a3 3 0 1 1-6 0 3 3 0 1 1 6 0Zm4 10a3 3 0 1 1-6 0 3 3 0 1 1 6 0Z")
    val Filter by glyph("Filter", "M3 4h18v2l-7 8v5l-4 2v-7L3 6Z")
    val Shield by glyph("Shield", "M12 2q4 3 9 4c0 8-3 13-9 16Q3 18 3 6q5-1 9-4Zm-4 10 3 3 5-6")
    val Image by glyph("Image", "M5 3h14q2 0 2 2v14q0 2-2 2H5q-2 0-2-2V5q0-2 2-2ZM3 17l6-6 4 4 3-3 5 5M17 8a1.5 1.5 0 1 1-3 0 1.5 1.5 0 1 1 3 0Z")
    val Video by glyph("Video", "M3 7q0-2 2-2h9q2 0 2 2v10q0 2-2 2H5q-2 0-2-2ZM16 10l5-3v10l-5-3Z")
    val Doc by glyph("Doc", "M6 3h8l5 5v13H6ZM14 3v5h5M9 13h6M9 17h4")
    val File by glyph("File", "M6 3h8l5 5v13H6ZM14 3v5h5")
    val Eye by glyph("Eye", "M2 12q10-16 20 0-10 16-20 0Zm13 0a3 3 0 1 1-6 0 3 3 0 1 1 6 0Z")
    val Edit by glyph("Edit", "m4 15 12-12 5 5L9 20l-6 1ZM13 6l5 5")
    val Copy by glyph("Copy", "M9 9h12v12H9ZM15 5V3H3v12h2")
    val Bolt by glyph("Bolt", "m14 2-11 12h8l-1 8 11-12h-8Z")
    val Alert by glyph("Alert", "M12 3 2 21h20ZM12 10v4m0 3v.3")
    val Up by glyph("Up", "M12 20V4l-6 6m6-6 6 6")
    val Down by glyph("Down", "M12 4v16l-6-6m6 6 6-6")
    val Lock by glyph("Lock", "M5 10h14v11H5ZM8 10V7a4 4 0 1 1 8 0v3m-4 4v3")
    val Phone by glyph("Phone", "M6 2h12v20H6zM11 18h2")
    val Play by glyph("Play", "M6 4l14 8-14 8V4Z")
    val Pause by glyph("Pause", "M7 5h3v14H7ZM14 5h3v14h-3Z")
    val X by glyph("X", "M6 6l12 12M18 6 6 18")
}
