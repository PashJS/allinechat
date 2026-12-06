package com.alline.chat

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.Bold
import com.adamglin.phosphoricons.Fill
import com.adamglin.phosphoricons.fill.MapPin
import com.adamglin.phosphoricons.fill.Star
// Regular (rounded outline)
import com.adamglin.phosphoricons.regular.Check as CheckRegular
import com.adamglin.phosphoricons.regular.MagnifyingGlass
import com.adamglin.phosphoricons.regular.Archive
import com.adamglin.phosphoricons.regular.Star
import com.adamglin.phosphoricons.regular.Heart
import com.adamglin.phosphoricons.regular.Eye
import com.adamglin.phosphoricons.regular.ChartBar
import com.adamglin.phosphoricons.regular.ShareNetwork
import com.adamglin.phosphoricons.regular.CameraRotate
import com.adamglin.phosphoricons.regular.PencilSimple
import com.adamglin.phosphoricons.regular.DownloadSimple
import com.adamglin.phosphoricons.regular.Trash
import com.adamglin.phosphoricons.regular.Copy
import com.adamglin.phosphoricons.regular.Camera
import com.adamglin.phosphoricons.regular.PencilSimpleLine
import com.adamglin.phosphoricons.regular.Numpad
import com.adamglin.phosphoricons.regular.Devices
import com.adamglin.phosphoricons.regular.BookmarkSimple
import com.adamglin.phosphoricons.regular.Bluetooth
import com.adamglin.phosphoricons.regular.HardDrives
import com.adamglin.phosphoricons.regular.Shield
import com.adamglin.phosphoricons.regular.Info
import com.adamglin.phosphoricons.regular.PlayCircle
import com.adamglin.phosphoricons.regular.UserPlus
import com.adamglin.phosphoricons.regular.Palette
import com.adamglin.phosphoricons.regular.BellSlash
import com.adamglin.phosphoricons.regular.Bell
import com.adamglin.phosphoricons.regular.HandPalm
import com.adamglin.phosphoricons.regular.Lightning
import com.adamglin.phosphoricons.regular.LightningSlash
import com.adamglin.phosphoricons.regular.Flag
import com.adamglin.phosphoricons.regular.ChatCircleText
import com.adamglin.phosphoricons.regular.Prohibit
import com.adamglin.phosphoricons.regular.FileText
import com.adamglin.phosphoricons.regular.FileAudio
import com.adamglin.phosphoricons.regular.FileVideo
import com.adamglin.phosphoricons.regular.FileImage
import com.adamglin.phosphoricons.regular.FilePdf
import com.adamglin.phosphoricons.regular.FileZip
import com.adamglin.phosphoricons.regular.FileDoc
import com.adamglin.phosphoricons.regular.FileXls
import com.adamglin.phosphoricons.regular.FilePpt
import com.adamglin.phosphoricons.regular.FileCode
import com.adamglin.phosphoricons.regular.Globe
import com.adamglin.phosphoricons.regular.ChatCircle
import com.adamglin.phosphoricons.regular.ChatText
import com.adamglin.phosphoricons.regular.PhoneX
import com.adamglin.phosphoricons.regular.BatteryFull
import com.adamglin.phosphoricons.regular.Sparkle
import com.adamglin.phosphoricons.regular.Paperclip
import com.adamglin.phosphoricons.regular.PlusCircle
import com.adamglin.phosphoricons.regular.ArrowBendUpLeft
import com.adamglin.phosphoricons.regular.SignOut
import com.adamglin.phosphoricons.regular.Question
import com.adamglin.phosphoricons.regular.Envelope
import com.adamglin.phosphoricons.regular.User
import com.adamglin.phosphoricons.regular.ShieldCheck
import com.adamglin.phosphoricons.regular.CloudArrowUp
import com.adamglin.phosphoricons.regular.UserSwitch
import com.adamglin.phosphoricons.regular.Smiley
import com.adamglin.phosphoricons.bold.Warning
import com.adamglin.phosphoricons.regular.Clock
import com.adamglin.phosphoricons.regular.EyeSlash
import com.adamglin.phosphoricons.regular.Hourglass
import com.adamglin.phosphoricons.regular.CurrencyDollar
import com.adamglin.phosphoricons.regular.Gift
import com.adamglin.phosphoricons.regular.Waveform
import com.adamglin.phosphoricons.regular.Headset
import com.adamglin.phosphoricons.regular.RocketLaunch
import com.adamglin.phosphoricons.fill.CheckCircle
// Bold (crisp affordances: chevrons, arrows, check, plus, dots)
import com.adamglin.phosphoricons.bold.X
import com.adamglin.phosphoricons.bold.CaretLeft
import com.adamglin.phosphoricons.bold.CaretRight
import com.adamglin.phosphoricons.bold.CaretDown
import com.adamglin.phosphoricons.bold.Check
import com.adamglin.phosphoricons.bold.ArrowUp
import com.adamglin.phosphoricons.bold.ArrowLeft
import com.adamglin.phosphoricons.bold.ArrowRight
import com.adamglin.phosphoricons.bold.ArrowUpRight
import com.adamglin.phosphoricons.bold.ArrowDownLeft
import com.adamglin.phosphoricons.bold.ArrowCounterClockwise
import com.adamglin.phosphoricons.bold.Plus
import com.adamglin.phosphoricons.bold.DotsThree
import com.adamglin.phosphoricons.bold.DotsThreeVertical
import com.adamglin.phosphoricons.bold.UsersThree
// Fill (solid action glyphs: call/media controls, send, badges)
import com.adamglin.phosphoricons.fill.VideoCamera
import com.adamglin.phosphoricons.fill.VideoCameraSlash
import com.adamglin.phosphoricons.fill.Microphone
import com.adamglin.phosphoricons.fill.MicrophoneSlash
import com.adamglin.phosphoricons.fill.Play
import com.adamglin.phosphoricons.fill.Pause
import com.adamglin.phosphoricons.fill.Phone
import com.adamglin.phosphoricons.fill.PhoneSlash
import com.adamglin.phosphoricons.fill.SpeakerHigh
import com.adamglin.phosphoricons.fill.SpeakerSlash
import com.adamglin.phosphoricons.fill.SealCheck
import com.adamglin.phosphoricons.fill.Heart
import com.adamglin.phosphoricons.fill.CellSignalFull
import com.adamglin.phosphoricons.fill.Bookmark
import com.adamglin.phosphoricons.fill.PaperPlaneTilt
import com.adamglin.phosphoricons.fill.Lock
import com.adamglin.phosphoricons.fill.CameraPlus
import com.adamglin.phosphoricons.fill.SkipBack
import com.adamglin.phosphoricons.fill.SkipForward
import com.adamglin.phosphoricons.fill.MusicNote
import com.adamglin.phosphoricons.fill.MusicNotesPlus
import com.adamglin.phosphoricons.fill.ArrowCounterClockwise
import com.adamglin.phosphoricons.fill.ArrowClockwise
import com.adamglin.phosphoricons.fill.Playlist
// Footer tabs — Regular (unselected) + Fill (selected). Fill variants are
// aliased because the simple name collides with the Regular import.
import com.adamglin.phosphoricons.regular.Users
import com.adamglin.phosphoricons.regular.Gear
import com.adamglin.phosphoricons.fill.ChatCircle as ChatCircleFilled
import com.adamglin.phosphoricons.fill.Users as UsersFilled
import com.adamglin.phosphoricons.fill.Gear as GearFilled
import com.adamglin.phosphoricons.fill.PencilSimple as PencilSimpleFill

/**
 * Central Material→Phosphor icon mapping. Every icon the app draws is named
 * here after its old Material name, so call sites read `AppIcons.Search`
 * instead of `Icons.Rounded.Search`. Keeping the mapping in one place means
 * weight choices (Regular outline / Bold affordances / Fill action glyphs)
 * and any future swaps happen here, not scattered across the UI.
 */
object AppIcons {
    // Navigation / affordances (Bold for crisp small glyphs).
    val Close: ImageVector = SFIcons.Xmark
    // The back chevron: bigger and bolder than SF's regular chevron.left (which fills about
    // half its box), a thick round-capped stroke over seven tenths of it.
    val ArrowBackIosNew: ImageVector by lazy {
        ImageVector.Builder("BackChevron", 24.dp, 24.dp, 24f, 24f).path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 3.3f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(15.6f, 3.5f)
            lineTo(7.2f, 12f)
            lineTo(15.6f, 20.5f)
        }.build()
    }
    val ArrowBack: ImageVector = SFIcons.ArrowLeft
    val ArrowForward: ImageVector = SFIcons.ArrowRight
    // SFIcons.ChevronRight came out of the icon map as a copy of ChevronLeft
    // (both entries point at the same code point), so every "›" drew as "‹".
    // Built by mirroring ChevronLeft's own path rather than redrawing a glyph.
    val ChevronRight: ImageVector by lazy { mirrored(SFIcons.ChevronLeft, "ChevronRight") }
    val KeyboardArrowDown: ImageVector = SFIcons.ChevronDown
    /** The app's checkmark, everywhere. Points at [AllineCheck] (Alline's own
     *  mark) so every tick in the app is the brand one — call sites that render
     *  it through `Icon` still control the colour via `tint`, which is why the
     *  selection chips can keep drawing it white on a coloured background. */
    val Check: ImageVector = SFIcons.Checkmark
    /** Kept as an alias so older call sites keep compiling. */
    val CheckThin: ImageVector = SFIcons.Checkmark
    val Add: ImageVector = SFIcons.Plus
    // Screen-time limits: a clock face for "between these hours", an hourglass
    // for "this much per day".
    val Schedule: ImageVector = SFIcons.Clock
    val Timer: ImageVector = SFIcons.Timer
    // Security checkup: marks a line as "worth a look" (not an error).
    val Warning: ImageVector = SFIcons.ExclamationmarkTriangle
    val ArrowUpward: ImageVector = SFIcons.ArrowUp
    val NorthEast: ImageVector = SFIcons.ArrowUpRight
    val SouthWest: ImageVector = SFIcons.ArrowDownLeft
    val Replay: ImageVector = SFIcons.ArrowCounterclockwise
    val MoreHoriz: ImageVector = SFIcons.Ellipsis
    val MoreVert: ImageVector = SFIcons.Ellipsis

    // Call / media controls (Fill).
    val Call: ImageVector = SFIcons.PhoneFill
    val CallEnd: ImageVector = SFIcons.PhoneDownFill
    val CallMissed: ImageVector = SFIcons.PhoneArrowDownLeft
    val Videocam: ImageVector = SFIcons.VideoFill
    val Screenshot: ImageVector = SFIcons.Screenshot
    val VideocamOff: ImageVector = SFIcons.VideoSlash
    val FlipCameraIos: ImageVector = SFIcons.CameraRotate
    val Mic: ImageVector = SFIcons.Mic
    val MicOff: ImageVector = SFIcons.MicSlash
    val PlayArrow: ImageVector = SFIcons.PlayFill
    val Pause: ImageVector = SFIcons.PauseFill
    val PlayCircleOutline: ImageVector = SFIcons.PlayCircle
    val VolumeUp: ImageVector = SFIcons.SpeakerWave
    val VolumeOff: ImageVector = SFIcons.SpeakerSlash
    val Bluetooth: ImageVector = SFIcons.DotRadiowavesLeftAndRight
    val Dialpad: ImageVector = SFIcons.CircleGrid3x3
    val SignalCellular4Bar: ImageVector = SFIcons.AntennaRadiowavesLeftAndRight
    val FlashOn: ImageVector = SFIcons.Bolt
    val FlashAuto: ImageVector = SFIcons.Bolt
    val FlashOff: ImageVector = SFIcons.BoltSlash
    val PhotoCamera: ImageVector = SFIcons.Camera
    val PhotoCameraFill: ImageVector = SFIcons.CameraFill

    // Music / transport controls.
    val MusicNote: ImageVector = SFIcons.MusicNote
    val MusicNotesPlus: ImageVector = SFIcons.MusicNoteList
    val SkipBack: ImageVector = SFIcons.Backward
    val SkipForward: ImageVector = SFIcons.Forward
    val Replay10: ImageVector = SFIcons.ArrowCounterclockwise
    val Forward10: ImageVector = SFIcons.ArrowClockwise
    val Playlist: ImageVector = SFIcons.ListBullet

    // Messaging / actions.
    val Send: ImageVector = SFIcons.PaperplaneFill
    val Reply: ImageVector = SFIcons.ArrowshapeTurnUpLeft
    val Message: ImageVector = SFIcons.BubbleLeft
    val ChatBubble: ImageVector = SFIcons.BubbleLeft
    val Search: ImageVector = SFIcons.Magnifyingglass
    val Share: ImageVector = SFIcons.SquareAndArrowUp
    val Edit: ImageVector = SFIcons.SquareAndPencil
    val EditFill: ImageVector = SFIcons.SquareAndPencil
    val DriveFileRenameOutline: ImageVector = SFIcons.Pencil
    val ContentCopy: ImageVector = SFIcons.DocOnDoc
    val Download: ImageVector = SFIcons.SquareAndArrowDown
    val DeleteOutline: ImageVector = SFIcons.Trash
    val AttachFile: ImageVector = SFIcons.Paperclip
    val Bookmark: ImageVector = SFIcons.BookmarkFill
    val BookmarkBorder: ImageVector = SFIcons.Bookmark
    val AddCircle: ImageVector = SFIcons.PlusCircle
    val Archive: ImageVector = SFIcons.Folder
    // Outline vs filled says whether the chat is starred, so the peek menu
    // reads as a toggle rather than a button that fires the same way twice.
    val Star: ImageVector = SFIcons.Star
    val StarFill: ImageVector = SFIcons.StarFill

    // People / groups.
    val PersonAdd: ImageVector = SFIcons.PersonCropCircleBadgePlus
    val GroupAdd: ImageVector = SFIcons.Person2Fill

    // Status / badges / settings.
    val Verified: ImageVector = SFIcons.CheckmarkCircleFill
    val Lock: ImageVector = SFIcons.LockFill
    val Notifications: ImageVector = SFIcons.Bell
    val NotificationsOff: ImageVector = SFIcons.BellSlash
    val Shield: ImageVector = SFIcons.ShieldFill
    val PrivacyTip: ImageVector = SFIcons.Shield
    val Palette: ImageVector = SFIcons.Paintpalette
    val Devices: ImageVector = SFIcons.Display
    val Storage: ImageVector = SFIcons.Internaldrive
    val BatteryFull: ImageVector = SFIcons.Battery
    val AutoAwesome: ImageVector = SFIcons.Sparkles
    val FrontHand: ImageVector = SFIcons.HandRaised
    val Flag: ImageVector = SFIcons.Flag
    val Feedback: ImageVector = SFIcons.BubbleLeft
    val Description: ImageVector = SFIcons.Doc

    // File-type glyphs (coded by extension — see fileTypeIcon()).
    val FileAudio: ImageVector = SFIcons.Waveform
    val FileVideo: ImageVector = SFIcons.Film
    val FileImage: ImageVector = SFIcons.Photo
    val FilePdf: ImageVector = SFIcons.RichtextPage
    val FileArchive: ImageVector = SFIcons.Archivebox
    val FileDoc: ImageVector = SFIcons.TextDocument
    val FileSheet: ImageVector = SFIcons.Tablecells
    val FileSlides: ImageVector = SFIcons.RectangleOnRectangle
    val FileCode: ImageVector = SFIcons.ChevronLeftForwardslashChevronRight
    val Globe: ImageVector = SFIcons.Globe

    /** Shared location: a map pin. */

    val LocationOn: ImageVector = SFIcons.Location

    val Block: ImageVector = SFIcons.Nosign
    val DoNotDisturbOn: ImageVector = SFIcons.MoonZzz
    val Logout: ImageVector = SFIcons.RectanglePortraitAndArrowRight
    val Help: ImageVector = SFIcons.QuestionmarkCircle

    // Icons.Default.* (Material "Filled" alias) used in a few screens.
    val CheckCircle: ImageVector = SFIcons.CheckmarkCircle
    val Email: ImageVector = SFIcons.EnvelopeFill
    val Person: ImageVector = SFIcons.PersonFill
    val Security: ImageVector = SFIcons.Lock
    val Phone: ImageVector = SFIcons.PhoneFill

    // Alline Plus benefit glyphs (Regular outline, drawn on gradient chips).
    val CloudUpload: ImageVector = SFIcons.IcloudAndArrowUp
    val SwitchAccount: ImageVector = SFIcons.PersonCropCircle
    val EmojiEmotions: ImageVector = SFIcons.FaceSmiling
    val VisibilityOff: ImageVector = SFIcons.EyeSlash
    val AttachMoney: ImageVector = SFIcons.Dollarsign
    val CardGiftcard: ImageVector = SFIcons.Gift
    val GraphicEq: ImageVector = SFIcons.WaveformPath
    val SupportAgent: ImageVector = SFIcons.Headphones
    val RocketLaunch: ImageVector = SFIcons.Paperplane

    // Channel-post interactions (reactions, views, polls).
    val Heart: ImageVector = SFIcons.Heart
    val HeartFill: ImageVector = SFIcons.HeartFill
    val Eye: ImageVector = SFIcons.Eye
    val Poll: ImageVector = SFIcons.ChartBar

    // Footer / bottom-tab icons (Regular = unselected, Fill = selected).
    val Home: ImageVector = SFIcons.HouseFill
    val ChatsTab: ImageVector = SFIcons.Bubbles
    val ContactsTab: ImageVector = SFIcons.PersonCropCircleFill
    val SettingsTab: ImageVector = SFIcons.Gear
    val ChatsTabFill: ImageVector = SFIcons.Bubbles
    val ContactsTabFill: ImageVector = SFIcons.PersonCropCircleFill
    val SettingsTabFill: ImageVector = SFIcons.Gear

    /**
     * Alline's own checkmark — a single round-capped stroke, from the brand SVG
     * (viewBox 1633x1489, stroke 300), rendered in Alline blue.
     *
     * Built as a stroked path rather than a filled outline so the round caps and
     * joins stay true at any size; the default width/height keep the source
     * aspect ratio (1633:1489) so it never renders squashed.
     */
    val AllineCheck: ImageVector by lazy {
        ImageVector.Builder(
            name = "AllineCheck",
            defaultWidth = 22.dp,
            defaultHeight = 20.dp,
            viewportWidth = 1633f,
            viewportHeight = 1489f
        ).apply {
            path(
                stroke = SolidColor(Color(0xFF0077FF)),
                strokeLineWidth = 290f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(150f, 834.012f)
                lineTo(654f, 1338.01f)
                lineTo(1482f, 150.012f)
            }
        }.build()
    }

    /**
     * Alline's checkmark-in-circle — same tick as [AllineCheck] ringed by an
     * outline circle, from the brand SVG (viewBox 3734x3681, stroke 300).
     * Used with `Icon(tint = …)` so callers can recolour it (e.g. the user's
     * chosen accent) — the vector's own colour is overridden by the tint's
     * SrcIn blend, same as every other AppIcons entry.
     */
    val AllineCheckCircle: ImageVector by lazy {
        ImageVector.Builder(
            name = "AllineCheckCircle",
            defaultWidth = 20.dp,
            defaultHeight = 20.dp,
            viewportWidth = 3734f,
            viewportHeight = 3681f
        ).apply {
            path(
                stroke = SolidColor(Color(0xFF0077FF)),
                strokeLineWidth = 380f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(1200.75f, 1930.25f)
                lineTo(1704.75f, 2434.25f)
                lineTo(2532.75f, 1246.25f)
            }
            path(
                stroke = SolidColor(Color(0xFF0077FF)),
                strokeLineWidth = 360f
            ) {
                moveTo(585.922f, 713.442f)
                curveTo(4.69269f, 1374.24f, 4.69269f, 2306.14f, 585.922f, 2966.94f)
                curveTo(1246.72f, 3718.2f, 2487.12f, 3718.21f, 3147.92f, 2966.95f)
                curveTo(3729.15f, 2306.15f, 3729.15f, 1374.25f, 3147.92f, 713.449f)
                curveTo(2487.12f, -37.8112f, 1246.72f, -37.8185f, 585.922f, 713.442f)
                close()
            }
        }.build()
    }
}

/** [src] flipped left-to-right, path for path — the same glyph facing the other way. */
private fun mirrored(src: ImageVector, name: String): ImageVector {
    val b = ImageVector.Builder(
        name = name,
        defaultWidth = src.defaultWidth,
        defaultHeight = src.defaultHeight,
        viewportWidth = src.viewportWidth,
        viewportHeight = src.viewportHeight
    )
    fun copy(group: VectorGroup) {
        for (node in group) when (node) {
            is VectorPath -> b.addPath(
                pathData = node.pathData,
                pathFillType = node.pathFillType,
                name = node.name,
                fill = node.fill,
                fillAlpha = node.fillAlpha,
                stroke = node.stroke,
                strokeAlpha = node.strokeAlpha,
                strokeLineWidth = node.strokeLineWidth,
                strokeLineCap = node.strokeLineCap,
                strokeLineJoin = node.strokeLineJoin,
                strokeLineMiter = node.strokeLineMiter
            )
            is VectorGroup -> {
                b.addGroup(
                    name = node.name, rotate = node.rotation, pivotX = node.pivotX, pivotY = node.pivotY,
                    scaleX = node.scaleX, scaleY = node.scaleY, translationX = node.translationX,
                    translationY = node.translationY, clipPathData = node.clipPathData
                )
                copy(node)
                b.clearGroup()
            }
        }
    }
    b.addGroup(name = "mirror", scaleX = -1f, pivotX = src.viewportWidth / 2f)
    copy(src.root)
    b.clearGroup()
    return b.build()
}
