package to.spora.android.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import to.spora.android.R

// IBM Plex Sans (display + body) + IBM Plex Mono (labels + data), bundled as
// assets: full Cyrillic incl. the be-specific Ў ў І і, and no runtime font
// fetch on a censored/GMS-less first launch (spec §3.3.1).
val PlexSans = FontFamily(
    Font(R.font.ibm_plex_sans_regular, FontWeight.Normal),
    Font(R.font.ibm_plex_sans_medium, FontWeight.Medium),
    Font(R.font.ibm_plex_sans_semibold, FontWeight.SemiBold),
    Font(R.font.ibm_plex_sans_bold, FontWeight.Bold),
)

val PlexMono = FontFamily(
    Font(R.font.ibm_plex_mono_regular, FontWeight.Normal),
    Font(R.font.ibm_plex_mono_medium, FontWeight.Medium),
)

// IBM Plex Sans Arabic (Latin included): the UI's typeface in Arabic. Files of
// their own rather than res/font-ar under the Latin names: Compose caches a
// font by its resource id for the process's life, so after a change of
// language the old typeface would stay.
val PlexSansArabic = FontFamily(
    Font(R.font.ibm_plex_sans_arabic_regular, FontWeight.Normal),
    Font(R.font.ibm_plex_sans_arabic_medium, FontWeight.Medium),
    Font(R.font.ibm_plex_sans_arabic_semibold, FontWeight.SemiBold),
)

// role: wordmark — SPORA is always typeset, never drawn, and Latin in every
// language
val Wordmark = TextStyle(
    fontFamily = PlexSans,
    fontWeight = FontWeight.Bold,
    fontSize = 13.sp,
    lineHeight = 13.sp,
    letterSpacing = 2.4.sp,
)

// Role mapping (design token → M3 slot). Micro-labels and statuses are mono
// and written already-uppercase in string resources.
val Typography = Typography(
    // role: stat — big numbers (reserved for the future stats header)
    displayLarge = TextStyle(
        fontFamily = PlexSans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 32.sp,
        lineHeight = 32.sp,
        letterSpacing = (-1).sp,
    ),
    // role: name — connection names, screen titles
    displayMedium = TextStyle(
        fontFamily = PlexSans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 17.sp,
        lineHeight = 20.sp,
        letterSpacing = (-0.2).sp,
    ),
    // role: display — hero titles, modal titles
    headlineLarge = TextStyle(
        fontFamily = PlexSans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 26.sp,
        lineHeight = 31.sp,
        letterSpacing = (-0.5).sp,
    ),
    // role: input text
    headlineMedium = TextStyle(
        fontFamily = PlexSans,
        fontWeight = FontWeight.Normal,
        fontSize = 21.sp,
        lineHeight = 27.sp,
    ),
    // role: page title — set like the wordmark
    titleMedium = Wordmark,
    // role: button label
    titleSmall = TextStyle(
        fontFamily = PlexSans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 14.sp,
        letterSpacing = 1.sp,
    ),
    // role: body
    bodyLarge = TextStyle(
        fontFamily = PlexSans,
        fontWeight = FontWeight.Normal,
        fontSize = 13.5.sp,
        lineHeight = 21.sp,
    ),
    // role: body small — hints, helpers, empty-state copy
    bodyMedium = TextStyle(
        fontFamily = PlexSans,
        fontWeight = FontWeight.Normal,
        fontSize = 11.5.sp,
        lineHeight = 17.sp,
    ),
    // role: micro label (mono, uppercase in source)
    labelSmall = TextStyle(
        fontFamily = PlexMono,
        fontWeight = FontWeight.Medium,
        fontSize = 9.5.sp,
        lineHeight = 12.sp,
        letterSpacing = 1.4.sp,
    ),
    // role: status (mono, uppercase in source)
    labelMedium = TextStyle(
        fontFamily = PlexMono,
        fontWeight = FontWeight.Medium,
        fontSize = 10.sp,
        lineHeight = 13.sp,
        letterSpacing = 0.6.sp,
    ),
    // role: data — URLs, timestamps
    labelLarge = TextStyle(
        fontFamily = PlexMono,
        fontWeight = FontWeight.Normal,
        fontSize = 11.sp,
        lineHeight = 15.sp,
    ),
)

// Arabic: joined letters, so no letter-spacing (it breaks the joins) and no
// mono (Plex Mono has no Arabic); no capitals to carry the small labels, so
// they are set larger, and the letters reach further above and below the line.
private fun TextStyle.arabic(fontSize: TextUnit, lineHeight: TextUnit) = copy(
    fontFamily = PlexSansArabic,
    fontWeight = if (fontWeight == FontWeight.Bold) FontWeight.SemiBold else fontWeight,
    fontSize = fontSize,
    lineHeight = lineHeight,
    letterSpacing = 0.sp,
)

val ArabicTypography = Typography(
    displayLarge = Typography.displayLarge.arabic(32.sp, 44.sp),
    displayMedium = Typography.displayMedium.arabic(17.sp, 25.sp),
    headlineLarge = Typography.headlineLarge.arabic(26.sp, 38.sp),
    headlineMedium = Typography.headlineMedium.arabic(20.sp, 30.sp),
    titleMedium = Typography.titleMedium.arabic(16.sp, 24.sp),
    titleSmall = Typography.titleSmall.arabic(15.sp, 22.sp),
    bodyLarge = Typography.bodyLarge.arabic(14.sp, 23.sp),
    bodyMedium = Typography.bodyMedium.arabic(12.5.sp, 20.sp),
    labelSmall = Typography.labelSmall.arabic(12.sp, 18.sp),
    labelMedium = Typography.labelMedium.arabic(11.5.sp, 17.sp),
    labelLarge = Typography.labelLarge.arabic(12.sp, 18.sp),
)

/**
 * For links, addresses, tokens and ids: mono and left to right in every
 * language, so that their punctuation stays where it belongs.
 */
fun TextStyle.ltrData(): TextStyle =
    copy(fontFamily = PlexMono, letterSpacing = 0.sp, textDirection = TextDirection.Ltr)
