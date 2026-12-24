package com.example.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/**
 * Lightweight local Material-style 24dp vector icon registry containing only the icons PurrMo
 * uses beyond `material-icons-core`. Eliminates the multi-megabyte `material-icons-extended`
 * dependency while keeping 100% crisp vector rendering.
 */
object PurrMoIcons {

    private fun vector(
        name: String,
        autoMirror: Boolean = false,
        vararg paths: String,
    ): ImageVector {
        val builder = ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
            autoMirror = autoMirror,
        )
        val fill = SolidColor(Color.Black)
        paths.forEach { d ->
            builder.addPath(
                pathData = PathParser().parsePathString(d).toNodes(),
                fill = fill,
            )
        }
        return builder.build()
    }

    val AutoAwesome: ImageVector by lazy {
        vector(
            "AutoAwesome",
            false,
            "M19,9l1.25,-2.75L23,5l-2.75,-1.25L19,1l-1.25,2.75L15,5l2.75,1.25L19,9z" +
                "M11.5,9.5L9,4L6.5,9.5L1,12l5.5,2.5L9,20l2.5,-5.5L17,12L11.5,9.5z" +
                "M19,15l-1.25,2.75L15,19l2.75,1.25L19,23l1.25,-2.75L23,19l-2.75,-1.25L19,15z",
        )
    }

    val AutoAwesomeOutlined: ImageVector by lazy {
        vector(
            "AutoAwesomeOutlined",
            false,
            "M19,9l1.25,-2.75L23,5l-2.75,-1.25L19,1l-1.25,2.75L15,5l2.75,1.25L19,9z" +
                "M19,15l-1.25,2.75L15,19l2.75,1.25L19,23l1.25,-2.75L23,19l-2.75,-1.25L19,15z" +
                "M11.5,9.5L9,4L6.5,9.5L1,12l5.5,2.5L9,20l2.5,-5.5L17,12L11.5,9.5z" +
                "M9.99,12.99L9,15.17l-0.99,-2.18L5.83,12l2.18,-0.99L9,8.83l0.99,2.18L12.17,12L9.99,12.99z",
        )
    }

    val VideoLibrary: ImageVector by lazy {
        vector(
            "VideoLibrary",
            false,
            "M4,6H2v14c0,1.1 0.9,2 2,2h14v-2H4V6z" +
                "M20,2H8c-1.1,0 -2,0.9 -2,2v12c0,1.1 0.9,2 2,2h12c1.1,0 2,-0.9 2,-2V4c0,-1.1 -0.9,-2 -2,-2z" +
                "M12,14.5v-9l6,4.5 -6,4.5z",
        )
    }

    val VideoLibraryOutlined: ImageVector by lazy {
        vector(
            "VideoLibraryOutlined",
            false,
            "M4,6H2v14c0,1.1 0.9,2 2,2h14v-2H4V6z" +
                "M20,2H8c-1.1,0 -2,0.9 -2,2v12c0,1.1 0.9,2 2,2h12c1.1,0 2,-0.9 2,-2V4c0,-1.1 -0.9,-2 -2,-2z" +
                "M20,16H8V4h12v12z" +
                "M12,5.5v9l6,-4.5z",
        )
    }

    val DarkMode: ImageVector by lazy {
        vector(
            "DarkMode",
            false,
            "M11.01,3.05C6.51,3.54 3,7.36 3,12c0,4.97 4.03,9 9,9c4.63,0 8.45,-3.5 8.95,-8c0.09,-0.79 -0.78,-1.42 -1.54,-0.95" +
                "c-0.84,0.54 -1.84,0.85 -2.91,0.85c-2.98,0 -5.4,-2.42 -5.4,-5.4c0,-1.06 0.31,-2.06 0.84,-2.89" +
                "C12.39,3.94 11.9,2.98 11.01,3.05z",
        )
    }

    val LightMode: ImageVector by lazy {
        vector(
            "LightMode",
            false,
            "M12,7c-2.76,0 -5,2.24 -5,5s2.24,5 5,5s5,-2.24 5,-5S14.76,7 12,7z" +
                "M12,1c-0.55,0 -1,0.45 -1,1v2c0,0.55 0.45,1 1,1s1,-0.45 1,-1V2C13,1.45 12.55,1 12,1z" +
                "M12,19c-0.55,0 -1,0.45 -1,1v2c0,0.55 0.45,1 1,1s1,-0.45 1,-1v-2C13,19.45 12.55,19 12,19z" +
                "M23,12c0,-0.55 -0.45,-1 -1,-1h-2c-0.55,0 -1,0.45 -1,1s0.45,1 1,1h2C22.55,13 23,12.55 23,12z" +
                "M5,12c0,-0.55 -0.45,-1 -1,-1H2c-0.55,0 -1,0.45 -1,1s0.45,1 1,1h2C4.55,13 5,12.55 5,12z" +
                "M19.07,4.93c-0.39,-0.39 -1.02,-0.39 -1.41,0l-1.41,1.41c-0.39,0.39 -0.39,1.02 0,1.41s1.02,0.39 1.41,0l1.41,-1.41C19.46,5.95 19.46,5.32 19.07,4.93z" +
                "M7.76,16.24c-0.39,-0.39 -1.02,-0.39 -1.41,0l-1.41,1.41c-0.39,0.39 -0.39,1.02 0,1.41s1.02,0.39 1.41,0l1.41,-1.41C8.15,17.26 8.15,16.63 7.76,16.24z" +
                "M6.34,7.76c0.39,-0.39 0.39,-1.02 0,-1.41L4.93,4.93c-0.39,-0.39 -1.02,-0.39 -1.41,0s-0.39,1.02 0,1.41l1.41,1.41C5.32,8.15 5.95,8.15 6.34,7.76z" +
                "M19.07,19.07c0.39,-0.39 0.39,-1.02 0,-1.41l-1.41,-1.41c-0.39,-0.39 -1.02,-0.39 -1.41,0s-0.39,1.02 0,1.41l1.41,1.41C18.05,19.46 18.68,19.46 19.07,19.07z",
        )
    }

    val Pets: ImageVector by lazy {
        vector(
            "Pets",
            false,
            "M4.5,9.5m-2.5,0a2.5,2.5 0,1 1,5 0a2.5,2.5 0,1 1,-5 0",
            "M9,5.5m-2.5,0a2.5,2.5 0,1 1,5 0a2.5,2.5 0,1 1,-5 0",
            "M15,5.5m-2.5,0a2.5,2.5 0,1 1,5 0a2.5,2.5 0,1 1,-5 0",
            "M19.5,9.5m-2.5,0a2.5,2.5 0,1 1,5 0a2.5,2.5 0,1 1,-5 0",
            "M17.34,14.86c-0.87,-1.02 -1.6,-1.89 -2.48,-2.91c-0.46,-0.54 -1.05,-1.08 -1.75,-1.32" +
                "c-0.11,-0.04 -0.22,-0.07 -0.33,-0.09c-0.25,-0.04 -0.52,-0.04 -0.78,-0.04s-0.53,0 -0.79,0.05" +
                "c-0.11,0.02 -0.22,0.05 -0.33,0.09c-0.7,0.24 -1.28,0.78 -1.75,1.32c-0.87,1.02 -1.6,1.89 -2.48,2.91" +
                "c-1.31,1.31 -2.92,2.76 -2.62,4.79c0.29,1.02 1.02,2.03 2.33,2.32c0.73,0.15 3.06,-0.44 5.54,-0.44h0.18" +
                "c2.48,0 4.81,0.58 5.54,0.44c1.31,-0.29 2.04,-1.31 2.33,-2.32C20.26,17.62 18.65,16.17 17.34,14.86z",
        )
    }

    val BatteryChargingFull: ImageVector by lazy {
        vector(
            "BatteryChargingFull",
            false,
            "M15.67,4H14V2h-4v2H8.33C7.6,4 7,4.6 7,5.33v15.33C7,21.4 7.6,22 8.33,22h7.33c0.74,0 1.34,-0.6 1.34,-1.33V5.33C17,4.6 16.4,4 15.67,4z" +
                "M11,20v-5.5H9L13,7v5.5h2L11,20z",
        )
    }

    val NotificationsActive: ImageVector by lazy {
        vector(
            "NotificationsActive",
            false,
            "M7.58,4.08L6.15,2.65C3.75,4.48 2.17,7.3 2.03,10.5h2c0.15,-2.65 1.51,-4.97 3.55,-6.42z" +
                "M19.97,10.5h2c-0.15,-3.2 -1.73,-6.02 -4.12,-7.85l-1.42,1.43c2.02,1.45 3.39,3.77 3.54,6.42z" +
                "M18,11c0,-3.07 -1.64,-5.64 -4.5,-6.32V4c0,-0.83 -0.67,-1.5 -1.5,-1.5s-1.5,0.67 -1.5,1.5v0.68" +
                "C7.63,5.36 6,7.92 6,11v5l-2,2v1h16v-1l-2,-2v-5z" +
                "M12,22c0.14,0 0.27,-0.01 0.4,-0.04c0.65,-0.14 1.18,-0.58 1.44,-1.18c0.1,-0.24 0.15,-0.5 0.15,-0.78h-4c0.01,1.1 0.9,2 2.01,2z",
        )
    }

    val MovieCreation: ImageVector by lazy {
        vector(
            "MovieCreation",
            false,
            "M18,4l2,4h-3l-2,-4h-2l2,4h-3l-2,-4H8l2,4H7L5,4H4c-1.1,0 -1.99,0.9 -1.99,2L2,18c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2V4h-4z",
        )
    }

    val VerticalAlignTop: ImageVector by lazy {
        vector(
            "VerticalAlignTop",
            false,
            "M8,11h3v10h2V11h3l-4,-4 -4,4zM4,3v2h16V3H4z",
        )
    }

    val Pause: ImageVector by lazy {
        vector(
            "Pause",
            false,
            "M8,19c1.1,0 2,-0.9 2,-2V7c0,-1.1 -0.9,-2 -2,-2s-2,0.9 -2,2v10c0,1.1 0.9,2 2,2z" +
                "M14,7v10c0,1.1 0.9,2 2,2s2,-0.9 2,-2V7c0,-1.1 -0.9,-2 -2,-2s-2,0.9 -2,2z",
        )
    }

    val RestartAlt: ImageVector by lazy {
        vector(
            "RestartAlt",
            false,
            "M12,5V2L8,6l4,4V7c3.31,0 6,2.69 6,6c0,2.97 -2.17,5.43 -5,5.91v2.02c3.95,-0.49 7,-3.85 7,-7.93c0,-4.42 -3.58,-8 -8,-8z" +
                "M6,13c0,-1.65 0.67,-3.15 1.76,-4.24L6.34,7.34C4.9,8.79 4,10.79 4,13c0,4.08 3.05,7.44 7,7.93v-2.02c-2.83,-0.48 -5,-2.94 -5,-5.91z",
        )
    }

    val PlaylistAdd: ImageVector by lazy {
        vector(
            "PlaylistAdd",
            true,
            "M14,10H3v2h11v-2zM14,6H3v2h11V6zM18,14v-4h-2v4h-4v2h4v4h2v-4h4v-2h-4zM3,16h7v-2H3v2z",
        )
    }

    val VolumeOff: ImageVector by lazy {
        vector(
            "VolumeOff",
            true,
            "M16.5,12c0,-1.77 -1.02,-3.29 -2.5,-4.03v2.21l2.45,2.45c0.03,-0.2 0.05,-0.41 0.05,-0.63z" +
                "M19,12c0,0.94 -0.2,1.82 -0.54,2.64l1.51,1.51C20.63,14.91 21,13.5 21,12c0,-4.28 -2.99,-7.86 -7,-8.77v2.06c2.89,0.86 5,3.54 5,6.71z" +
                "M4.27,3L3,4.27 7.73,9H3v6h4l5,5v-6.73l4.25,4.25c-0.67,0.52 -1.42,0.93 -2.25,1.18v2.06c1.38,-0.31 2.63,-0.95 3.69,-1.81L19.73,21 21,19.73l-9,-9L4.27,3z" +
                "M12,4L9.91,6.09 12,8.18V4z",
        )
    }

    val VolumeUp: ImageVector by lazy {
        vector(
            "VolumeUp",
            true,
            "M3,9v6h4l5,5V4L7,9H3z" +
                "M16.5,12c0,-1.77 -1.02,-3.29 -2.5,-4.03v8.05c1.48,-0.73 2.5,-2.25 2.5,-4.02z" +
                "M14,3.23v2.06c2.89,0.86 5,3.54 5,6.71s-2.11,5.85 -5,6.71v2.06c4.01,-0.91 7,-4.49 7,-8.77s-2.99,-7.86 -7,-8.77z",
        )
    }

    val HighQuality: ImageVector by lazy {
        vector(
            "HighQuality",
            false,
            "M19,4H5c-1.11,0 -2,0.9 -2,2v12c0,1.1 0.89,2 2,2h14c1.1,0 2,-0.9 2,-2V6c0,-1.1 -0.9,-2 -2,-2z" +
                "M11,15H9.5v-2h-2v2H6V9h1.5v2.5h2V9H11v6z" +
                "M18,14c0,0.55 -0.45,1 -1,1h-0.75v1.5h-1.5V15H14c-0.55,0 -1,-0.45 -1,-1v-4c0,-0.55 0.45,-1 1,-1h3c0.55,0 1,0.45 1,1v4z" +
                "M14.5,13.5h2v-3h-2v3z",
        )
    }

    val SaveAlt: ImageVector by lazy {
        vector(
            "SaveAlt",
            false,
            "M19,12v7H5v-7H3v7c0,1.1 0.9,2 2,2h14c1.1,0 2,-0.9 2,-2v-7h-2z" +
                "M13,12.67l2.59,-2.58L17,11.5l-5,5 -5,-5 1.41,-1.41L11,12.67V3h2z",
        )
    }

    val SlowMotionVideo: ImageVector by lazy {
        vector(
            "SlowMotionVideo",
            false,
            "M13.05,9.79L10,7.5v9l3.05,-2.29L16,12l-2.95,-2.21z" +
                "M13.05,9.79L10,7.5v9l3.05,-2.29L16,12l-2.95,-2.21z" +
                "M11,4.07V2.05c-2.01,0.2 -3.84,1 -5.32,2.21L7.1,5.69c1.11,-0.86 2.44,-1.44 3.9,-1.62z" +
                "M5.69,7.1L4.26,5.68C3.05,7.16 2.25,8.99 2.05,11h2.02c0.18,-1.46 0.76,-2.79 1.62,-3.9z" +
                "M4.07,13H2.05c0.2,2.01 1,3.84 2.21,5.32l1.43,-1.43c-0.86,-1.1 -1.44,-2.43 -1.62,-3.89z" +
                "M5.68,19.74C7.16,20.95 9,21.75 11,21.95v-2.02c-1.46,-0.18 -2.79,-0.76 -3.9,-1.62l-1.42,1.43z" +
                "M22,12c0,5.16 -3.92,9.42 -8.95,9.95v-2.02C16.97,19.41 20,16.05 20,12s-3.03,-7.41 -6.95,-7.93V2.05C18.08,2.58 22,6.84 22,12z",
        )
    }

    val Speed: ImageVector by lazy {
        vector(
            "Speed",
            false,
            "M20.38,8.57l-1.23,1.85a8,8 0,0 1,-0.22 7.58H5.07A8,8 0,0 1,15.58 6.85l1.85,-1.23A10,10 0,0 0,3.35 19a2,2 0,0 0,1.72 1h13.85a2,2 0,0 0,1.74 -1a10,10 0,0 0,-0.27 -10.44z" +
                "M10.59,15.41a2,2 0,0 0,2.83 0l5.66,-8.49l-8.49,5.66a2,2 0,0 0,0 2.83z",
        )
    }

    val SwapHoriz: ImageVector by lazy {
        vector(
            "SwapHoriz",
            false,
            "M6.99,11L3,15l3.99,4v-3H14v-2H6.99v-3zM21,9l-3.99,-4v3H10v2h7.01v3L21,9z",
        )
    }

    val Tune: ImageVector by lazy {
        vector(
            "Tune",
            false,
            "M3,17v2h6v-2H3zM3,5v2h10V5H3zM13,21v-2h8v-2h-8v-2h-2v6h2z" +
                "M7,9v2H3v2h4v2h2V9H7zM21,13v-2H11v2h10zM15,9h2V7h4V5h-4V3h-2v6z",
        )
    }

    val DeleteOutline: ImageVector by lazy {
        vector(
            "DeleteOutline",
            false,
            "M6,19c0,1.1 0.9,2 2,2h8c1.1,0 2,-0.9 2,-2V7H6v12z" +
                "M8,9h8v10H8V9z" +
                "M15.5,4l-1,-1h-5l-1,1H5v2h14V4z",
        )
    }

    val Bolt: ImageVector by lazy {
        vector(
            "Bolt",
            false,
            "M11,21h-1l1,-7H7.5c-0.58,0 -0.57,-0.32 -0.38,-0.66c0.19,-0.34 0.05,-0.08 0.07,-0.12" +
                "C8.48,10.94 10.42,7.54 13,3h1l-1,7h3.5c0.49,0 0.56,0.33 0.47,0.51l-0.07,0.15" +
                "C12.96,17.55 11,21 11,21z",
        )
    }

    val Memory: ImageVector by lazy {
        vector(
            "Memory",
            false,
            "M15,9H9v6h6V9zM13,13h-2v-2h2V13z" +
                "M21,11V9h-2V7c0,-1.1 -0.9,-2 -2,-2h-2V3h-2v2h-2V3H9v2H7C5.9,5 5,5.9 5,7v2H3v2h2v2H3v2h2v2" +
                "c0,1.1 0.9,2 2,2h2v2h2v-2h2v2h2v-2h2c1.1,0 2,-0.9 2,-2v-2h2v-2h-2v-2H21z" +
                "M17,17H7V7h10V17z",
        )
    }

    val Info: ImageVector by lazy {
        vector(
            "Info",
            false,
            "M11,7h2v2h-2V7zM11,11h2v6h-2V11z" +
                "M12,2C6.48,2 2,6.48 2,12s4.48,10 10,10s10,-4.48 10,-10S17.52,2 12,2z" +
                "M12,20c-4.41,0 -8,-3.59 -8,-8s3.59,-8 8,-8s8,3.59 8,8S16.41,20 12,20z",
        )
    }

    val Subtitles: ImageVector by lazy {
        vector(
            "Subtitles",
            false,
            "M20,4H4C2.9,4 2,4.9 2,6v12c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2V6C22,4.9 21.1,4 20,4z" +
                "M4,12h4v2H4V12zM14,18H4v-2h10V18zM20,18h-4v-2h4V18zM20,14H10v-2h10V14z",
        )
    }

    val SubtitlesOff: ImageVector by lazy {
        vector(
            "SubtitlesOff",
            false,
            "M20,4H6.83l2,2H20v11.17l1.76,1.76C21.91,18.65 22,18.34 22,18V6C22,4.9 21.1,4 20,4z" +
                "M18,10h-5.17l2,2H18V10z" +
                "M1.04,3.87l1.2,1.2C2.09,5.35 2,5.66 2,6v12c0,1.1 0.9,2 2,2h13.17l2.96,2.96l1.41,-1.41L2.45,2.45L1.04,3.87z" +
                "M4,6.83L7.17,10H6v2h2v-1.17L11.17,14H6v2h7.17l2,2H4V6.83z",
        )
    }

    val Schedule: ImageVector by lazy {
        vector(
            "Schedule",
            false,
            "M11.99,2C6.47,2 2,6.48 2,12s4.47,10 9.99,10C17.52,22 22,17.52 22,12S17.52,2 11.99,2z" +
                "M12,20c-4.42,0 -8,-3.58 -8,-8s3.58,-8 8,-8s8,3.58 8,8s-3.58,8 -8,8z" +
                "M12.5,7H11v6l5.25,3.15l0.75,-1.23l-4.5,-2.67V7z",
        )
    }

    val MyLocation: ImageVector by lazy {
        vector(
            "MyLocation",
            false,
            "M12,8c-2.21,0 -4,1.79 -4,4s1.79,4 4,4s4,-1.79 4,-4s-1.79,-4 -4,-4z" +
                "M20.94,11c-0.46,-4.17 -3.77,-7.48 -7.94,-7.94V1h-2v2.06C6.83,3.52 3.52,6.83 3.06,11H1v2h2.06" +
                "c0.46,4.17 3.77,7.48 7.94,7.94V23h2v-2.06c4.17,-0.46 7.48,-3.77 7.94,-7.94H23v-2H20.94z" +
                "M12,19c-3.87,0 -7,-3.13 -7,-7s3.13,-7 7,-7s7,3.13 7,7S15.87,19 12,19z",
        )
    }

    val Fullscreen: ImageVector by lazy {
        vector(
            "Fullscreen",
            false,
            "M7,14H5v5h5v-2H7v-3zm-2,-4h2V7h3V5H5v5zm12,7h-3v2h5v-5h-2v3zM14,5v2h3v3h2V5h-5z",
        )
    }

    val FullscreenExit: ImageVector by lazy {
        vector(
            "FullscreenExit",
            false,
            "M5,16h3v3h2v-5H5v2zm3,-8H5v2h5V5H8v3zm6,11h2v-3h3v-2h-5v5zm2,-11V5h-2v5h5V8h-3z",
        )
    }

    val FitScreen: ImageVector by lazy {
        vector(
            "FitScreen",
            false,
            "M17,4h3c1.1,0 2,0.9 2,2v2h-2V6h-3V4z" +
                "M4,8V6h3V4H4C2.9,4 2,4.9 2,6v2H4z" +
                "M20,16v2h-3v2h3c1.1,0 2,-0.9 2,-2v-2H20z" +
                "M7,18H4v-2H2v2c0,1.1 0.9,2 2,2h3V18z" +
                "M18,8H6v8h12V8z",
        )
    }

    val ScreenLockLandscape: ImageVector by lazy {
        vector(
            "ScreenLockLandscape",
            false,
            "M21,5H3C1.9,5 1,5.9 1,7v10c0,1.1 0.9,2 2,2h18c1.1,0 2,-0.9 2,-2V7C23,5.9 22.1,5 21,5z" +
                "M19,17H5V7h14V17z" +
                "M14.2,11v-0.8c0,-1.2 -1,-2.2 -2.2,-2.2s-2.2,1 -2.2,2.2V11c-0.4,0 -0.8,0.4 -0.8,0.8v3.4" +
                "c0,0.4 0.4,0.8 0.8,0.8h4.4c0.4,0 0.8,-0.4 0.8,-0.8v-3.4C15,11.4 14.6,11 14.2,11z" +
                "M13.2,11h-2.4v-0.8c0,-0.7 0.5,-1.2 1.2,-1.2s1.2,0.5 1.2,1.2V11z",
        )
    }

    val ScreenRotation: ImageVector by lazy {
        vector(
            "ScreenRotation",
            false,
            "M16.48,2.52c3.27,1.55 5.61,4.72 5.97,8.48h1.5C23.44,4.84 18.29,0 12,0l-0.66,0.03l3.81,3.81L16.48,2.52z" +
                "M10.23,1.75c-0.59,-0.59 -1.54,-0.59 -2.12,0L1.75,8.11c-0.59,0.59 -0.59,1.54 0,2.12l12.02,12.02" +
                "c0.59,0.59 1.54,0.59 2.12,0l6.36,-6.36c0.59,-0.59 0.59,-1.54 0,-2.12L10.23,1.75z" +
                "M14.83,21.19L2.81,9.17l6.36,-6.36l12.02,12.02L14.83,21.19z" +
                "M7.52,21.48C4.25,19.94 1.91,16.76 1.55,13H0.05C0.56,19.16 5.71,24 12,24l0.66,-0.03l-3.81,-3.81L7.52,21.48z",
        )
    }

    val ReplayIcon: ImageVector by lazy {
        vector(
            "ReplayIcon",
            false,
            "M12,5V1L7,6l5,5V7c3.31,0 6,2.69 6,6s-2.69,6 -6,6s-6,-2.69 -6,-6H4c0,4.42 3.58,8 8,8s8,-3.58 8,-8S16.42,5 12,5z",
        )
    }

    val ForwardIcon: ImageVector by lazy {
        vector(
            "ForwardIcon",
            false,
            "M18,13c0,3.31 -2.69,6 -6,6s-6,-2.69 -6,-6s2.69,-6 6,-6v4l5,-5l-5,-5v4c-4.42,0 -8,3.58 -8,8" +
                "c0,4.42 3.58,8 8,8s8,-3.58 8,-8H18z",
        )
    }

    val AudioTrack: ImageVector by lazy {
        vector(
            "AudioTrack",
            false,
            "M12,3v9.28c-0.47,-0.17 -0.97,-0.28 -1.5,-0.28C8.01,12 6,14.01 6,16.5S8.01,21 10.5,21" +
                "c2.31,0 4.2,-1.75 4.45,-4H15V6h4V3H12z",
        )
    }

    val BrightnessHigh: ImageVector by lazy {
        vector(
            "BrightnessHigh",
            false,
            "M20,8.69V4h-4.69L12,0.69L8.69,4H4v4.69L0.69,12L4,15.31V20h4.69L12,23.31L15.31,20H20v-4.69L23.31,12L20,8.69z" +
                "M12,18c-3.31,0 -6,-2.69 -6,-6s2.69,-6 6,-6s6,2.69 6,6S15.31,18 12,18z" +
                "M12,8c-2.21,0 -4,1.79 -4,4s1.79,4 4,4s4,-1.79 4,-4S14.21,8 12,8z",
        )
    }

    val BrightnessMedium: ImageVector by lazy {
        vector(
            "BrightnessMedium",
            false,
            "M20,15.31L23.31,12L20,8.69V4h-4.69L12,0.69L8.69,4H4v4.69L0.69,12L4,15.31V20h4.69L12,23.31L15.31,20H20V15.31z" +
                "M12,18V6c3.31,0 6,2.69 6,6S15.31,18 12,18z",
        )
    }

    val BrightnessLow: ImageVector by lazy {
        vector(
            "BrightnessLow",
            false,
            "M20,15.31L23.31,12L20,8.69V4h-4.69L12,0.69L8.69,4H4v4.69L0.69,12L4,15.31V20h4.69L12,23.31L15.31,20H20V15.31z" +
                "M12,18c-3.31,0 -6,-2.69 -6,-6s2.69,-6 6,-6s6,2.69 6,6S15.31,18 12,18z",
        )
    }

    val VolumeDown: ImageVector by lazy {
        vector(
            "VolumeDown",
            true,
            "M18.5,12c0,-1.77 -1.02,-3.29 -2.5,-4.03v8.05c1.48,-0.73 2.5,-2.25 2.5,-4.02z" +
                "M5,9v6h4l5,5V4L9,9H5z",
        )
    }
}
