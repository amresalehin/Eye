package com.amresalehin.emregallery.studio.imagetoolbox.develop

import androidx.compose.runtime.Immutable
import kotlin.math.abs

/**
 * Advanced LightCraft develop models: Point Color, Camera Calibration, RGB Channel Mixer,
 * Optics, Geometry/Perspective, Local Masks, Spot Removal (Heal/Clone), Red-Eye,
 * Lens Blur, Convert Negative, Vignette Styles, and Section Toggles.
 */

enum class VignetteStyle(val label: String) {
    HIGHLIGHT_PRIORITY("Highlight"),
    COLOR_PRIORITY("Color"),
    PAINT_OVERLAY("Paint")
}

// -----------------------------------------------------------------------------
// Point Color (targeted OkLCh color swatch adjustments)
// -----------------------------------------------------------------------------

@Immutable
data class PointColorEntry(
    val id: Long,
    val targetHueDeg: Float = 210f,    // 0..360 deg (OkLCh hue)
    val targetChroma: Float = 0.12f,   // 0..0.35
    val targetLightness: Float = 0.55f,// 0..1
    val hueShift: Float = 0f,          // -100..+100
    val satShift: Float = 0f,          // -100..+100
    val lumShift: Float = 0f,          // -100..+100
    val range: Float = 50f             // 10..100
) {
    val isIdentity: Boolean
        get() = abs(hueShift) < 0.1f && abs(satShift) < 0.1f && abs(lumShift) < 0.1f
}

// -----------------------------------------------------------------------------
// Camera Calibration (white-preserving primary Hue/Sat + Shadow Tint)
// -----------------------------------------------------------------------------

@Immutable
data class CameraCalibrationSettings(
    val shadowTint: Float = 0f, // -100..+100 (green..magenta in shadows)
    val redHue: Float = 0f,     // -100..+100
    val redSat: Float = 0f,     // -100..+100
    val greenHue: Float = 0f,   // -100..+100
    val greenSat: Float = 0f,   // -100..+100
    val blueHue: Float = 0f,    // -100..+100
    val blueSat: Float = 0f     // -100..+100
) {
    val isIdentity: Boolean
        get() = abs(shadowTint) < 0.1f &&
            abs(redHue) < 0.1f && abs(redSat) < 0.1f &&
            abs(greenHue) < 0.1f && abs(greenSat) < 0.1f &&
            abs(blueHue) < 0.1f && abs(blueSat) < 0.1f
}

// -----------------------------------------------------------------------------
// RGB Channel Mixer (3x3 linear matrix, percentages -200..+200)
// -----------------------------------------------------------------------------

@Immutable
data class ChannelMixerSettings(
    val rr: Float = 100f, val rg: Float = 0f, val rb: Float = 0f,
    val gr: Float = 0f, val gg: Float = 100f, val gb: Float = 0f,
    val br: Float = 0f, val bg: Float = 0f, val bb: Float = 100f
) {
    val isIdentity: Boolean
        get() = abs(rr - 100f) < 0.1f && abs(rg) < 0.1f && abs(rb) < 0.1f &&
            abs(gr) < 0.1f && abs(gg - 100f) < 0.1f && abs(gb) < 0.1f &&
            abs(br) < 0.1f && abs(bg) < 0.1f && abs(bb - 100f) < 0.1f

    companion object {
        val IDENTITY = ChannelMixerSettings()
        val INFRARED_SWAP = ChannelMixerSettings(
            rr = 0f, rg = 0f, rb = 100f,
            gr = 0f, gg = 100f, gb = 0f,
            br = 100f, bg = 0f, bb = 0f
        )
    }
}

// -----------------------------------------------------------------------------
// Optics (Lens Distortion, Optical Vignetting, Lateral CA, Defringe)
// -----------------------------------------------------------------------------

@Immutable
data class OpticsSettings(
    val distortion: Float = 0f,           // -100..+100 (barrel / pincushion)
    val vignetting: Float = 0f,           // -100..+100 (optical corner gain in stops)
    val vignetteMidpoint: Float = 50f,    // 0..100
    val caRed: Float = 0f,                // -100..+100 (lateral CA red scale)
    val caBlue: Float = 0f,               // -100..+100 (lateral CA blue scale)
    val defringePurple: Float = 0f,       // 0..100
    val defringeGreen: Float = 0f         // 0..100
) {
    val hasWarp: Boolean
        get() = abs(distortion) >= 0.1f ||
            abs(vignetting) >= 0.1f ||
            abs(caRed) >= 0.1f ||
            abs(caBlue) >= 0.1f

    val hasDefringe: Boolean
        get() = defringePurple >= 0.5f || defringeGreen >= 0.5f

    val isIdentity: Boolean
        get() = !hasWarp && !hasDefringe
}

// -----------------------------------------------------------------------------
// Geometry / Perspective Transform (Homography)
// -----------------------------------------------------------------------------

@Immutable
data class GeometrySettings(
    val vertical: Float = 0f,       // -100..+100
    val horizontal: Float = 0f,     // -100..+100
    val rotate: Float = 0f,         // -45..+45 deg
    val aspect: Float = 0f,         // -100..+100
    val scale: Float = 100f,        // 50..150 %
    val offsetX: Float = 0f,        // -100..+100 %
    val offsetY: Float = 0f,        // -100..+100 %
    val constrainCrop: Boolean = true
) {
    val isIdentity: Boolean
        get() = abs(vertical) < 0.1f &&
            abs(horizontal) < 0.1f &&
            abs(rotate) < 0.05f &&
            abs(aspect) < 0.1f &&
            abs(scale - 100f) < 0.1f &&
            abs(offsetX) < 0.1f &&
            abs(offsetY) < 0.1f
}

// -----------------------------------------------------------------------------
// Local Masking (Linear, Radial, Luminance, Color, Sky, Subject, Background)
// -----------------------------------------------------------------------------

enum class MaskShapeKind(val label: String) {
    SKY("Sky"),
    SUBJECT("Subject"),
    BACKGROUND("Background"),
    LINEAR_GRADIENT("Linear"),
    RADIAL_GRADIENT("Radial"),
    LUMINANCE_RANGE("Luma"),
    COLOR_RANGE("Color")
}

@Immutable
data class LocalMaskAdjustments(
    val exposure: Float = 0f,    // -3..+3 EV
    val contrast: Float = 0f,    // -100..+100
    val highlights: Float = 0f,  // -100..+100
    val shadows: Float = 0f,     // -100..+100
    val tempShift: Float = 0f,   // -100..+100
    val tintShift: Float = 0f,   // -100..+100
    val saturation: Float = 0f,  // -100..+100
    val hueShift: Float = 0f,    // -180..+180 deg
    val clarity: Float = 0f,     // -100..+100
    val dehaze: Float = 0f       // -100..+100
) {
    val isIdentity: Boolean
        get() = abs(exposure) < 0.005f &&
            abs(contrast) < 0.1f &&
            abs(highlights) < 0.1f &&
            abs(shadows) < 0.1f &&
            abs(tempShift) < 0.1f &&
            abs(tintShift) < 0.1f &&
            abs(saturation) < 0.1f &&
            abs(hueShift) < 0.1f &&
            abs(clarity) < 0.1f &&
            abs(dehaze) < 0.1f
}

@Immutable
data class DevelopMaskLayer(
    val id: Long,
    val name: String,
    val kind: MaskShapeKind,
    val enabled: Boolean = true,
    val inverted: Boolean = false,
    val opacity: Float = 100f,         // 0..100
    // Linear gradient start -> end, or Radial center (x0, y0)
    val x0: Float = 0.5f,
    val y0: Float = 0.0f,
    val x1: Float = 0.5f,
    val y1: Float = 0.55f,
    // Radial ellipse radii & feather
    val radiusX: Float = 0.35f,
    val radiusY: Float = 0.35f,
    val feather: Float = 50f,          // 0..100
    // Range mask bounds
    val rangeMin: Float = 0.0f,        // 0..1
    val rangeMax: Float = 0.5f,        // 0..1
    val rangeSmooth: Float = 25f,      // 0..100
    val targetHueDeg: Float = 220f,    // 0..360 (Color Range)
    val adjust: LocalMaskAdjustments = LocalMaskAdjustments()
) {
    val isActive: Boolean
        get() = enabled && opacity >= 0.5f && !adjust.isIdentity
}

// -----------------------------------------------------------------------------
// Spot Removal (Heal / Clone) & Red-Eye / Pet-Eye Correction
// -----------------------------------------------------------------------------

enum class SpotRemovalKind(val label: String) {
    HEAL("Heal"),
    CLONE("Clone")
}

@Immutable
data class SpotRemovalEntry(
    val id: Long,
    val kind: SpotRemovalKind = SpotRemovalKind.HEAL,
    val x: Float = 0.5f,          // normalized 0..1 target center
    val y: Float = 0.5f,
    val sourceX: Float = 0.42f,   // normalized 0..1 patch source center
    val sourceY: Float = 0.5f,
    val radius: Float = 0.04f,    // fraction of long edge (0.005..0.20)
    val feather: Float = 50f,     // 0..100
    val opacity: Float = 100f     // 0..100
)

@Immutable
data class RedEyeEntry(
    val id: Long,
    val x: Float = 0.5f,          // normalized 0..1
    val y: Float = 0.5f,
    val radius: Float = 0.035f,   // fraction of long edge (0.005..0.15)
    val darken: Float = 55f,      // 0..100
    val petEye: Boolean = false
)

// -----------------------------------------------------------------------------
// Lens Blur (Synthetic Depth-of-Field Bokeh)
// -----------------------------------------------------------------------------

enum class LensBlurFocusMode(val label: String) {
    SUBJECT("Subject"),
    RADIAL("Radial"),
    TILT_SHIFT("Tilt-Shift")
}

@Immutable
data class LensBlurSettings(
    val enabled: Boolean = false,
    val amount: Float = 45f,          // 0..100
    val bokehBoost: Float = 25f,      // 0..100
    val focusMode: LensBlurFocusMode = LensBlurFocusMode.RADIAL,
    val focusX: Float = 0.5f,         // 0..1
    val focusY: Float = 0.5f,         // 0..1
    val focusRadius: Float = 0.28f,   // 0.05..0.65
    val transition: Float = 45f       // 0..100
) {
    val isActive: Boolean
        get() = enabled && amount >= 0.5f
}

// -----------------------------------------------------------------------------
// Convert Negative (Optical Density Film Negative Inversion)
// -----------------------------------------------------------------------------

@Immutable
data class NegativeSettings(
    val enabled: Boolean = false,
    val isMonochrome: Boolean = false,
    val autoMeasureBase: Boolean = true,
    val densityGamma: Float = 0.65f,  // 0.35..1.40 (LightCraft NEGATIVE_GAMMA ~0.6)
    val blackPoint: Float = 0f,       // -50..+50
    val whitePoint: Float = 0f,       // -50..+50
    val warmth: Float = 0f,           // -100..+100
    val tint: Float = 0f              // -100..+100
) {
    val isActive: Boolean
        get() = enabled
}
