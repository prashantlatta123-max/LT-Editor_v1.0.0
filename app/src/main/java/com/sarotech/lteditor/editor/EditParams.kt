package com.sarotech.lteditor.editor

object MaskType {
    const val OFF = 0
    const val RADIAL = 1
    const val LINEAR = 2
    const val SUBJECT = 3
    const val BACKGROUND = 4
}

data class MaskLayer(
    var type: Int = MaskType.OFF,
    var centerX: Float = 0.5f,      // 0.0 to 1.0 (touch draggable)
    var centerY: Float = 0.5f,      // 0.0 to 1.0 (touch draggable)
    var radiusX: Float = 0.30f,     // 0.05 to 0.90 (radial width / linear span)
    var radiusY: Float = 0.30f,     // 0.05 to 0.90 (radial height)
    var angleDeg: Float = 90f,      // 0 to 360 (90 = top-down, 270 = bottom-up)
    var feather: Float = 0.45f,     // 0.05 to 1.0 (softness)
    var invert: Boolean = false,

    // Lightroom Local Color & Light Grading inside this Mask
    var exposure: Float = 0f,       // -1.5 to 1.5
    var contrast: Float = 0f,       // -0.5 to 0.5
    var highlights: Float = 0f,     // -1.0 to 1.0
    var shadows: Float = 0f,        // -1.0 to 1.0
    var warmth: Float = 0f,         // -0.5 to 0.5
    var tint: Float = 0f,           // -0.5 to 0.5
    var saturation: Float = 0f,     // -1.0 to 1.0
    var clarity: Float = 0f         // 0.0 to 1.0
) {
    fun resetAdjustments() {
        exposure = 0f; contrast = 0f; highlights = 0f; shadows = 0f
        warmth = 0f; tint = 0f; saturation = 0f; clarity = 0f
    }

    fun resetAll() {
        type = MaskType.OFF
        centerX = 0.5f; centerY = 0.5f
        radiusX = 0.30f; radiusY = 0.30f
        angleDeg = 90f; feather = 0.45f
        invert = false
        resetAdjustments()
    }
}

data class EditParams(
    // GCam HDR+ & Snapseed Ambiance
    var gcamHdr: Float = 0f,
    var ambiance: Float = 0f,

    // Light Controls
    var exposure: Float = 0f,
    var contrast: Float = 0f,
    var highlights: Float = 0f,
    var shadows: Float = 0f,
    var whites: Float = 0f,
    var blacks: Float = 0f,

    // Color Controls
    var warmth: Float = 0f,
    var tint: Float = 0f,
    var saturation: Float = 0f,
    var vibrance: Float = 0f,

    // Details & Film
    var popStructure: Float = 0f,
    var vignette: Float = 0f,
    var grain: Float = 0f,

    // Enhanced Pro DSLR Portrait Engine
    var portraitEnabled: Boolean = false,
    var apertureFStop: Float = 1.8f,    // f/1.2 (ultra creamy) to f/16.0 (subtle)
    var bokehShape: Int = 0,            // 0=Creamy, 1=Swirly, 2=Hex, 3=Anamorphic, 4=SoapBubble, 5=CatEye
    var bokehHighlight: Float = 0.45f,  // DSLR specular bokeh balls
    var bokehVibrance: Float = 0.15f,   // Richer background bokeh colors
    var edgeRefine: Float = 0.72f,      // Multi-scale edge-to-edge bilateral refinement
    var depthFalloff: Float = 0.55f,    // Realistic progressive lens depth falloff
    var subjectRelight: Float = 0.08f,  // Studio face/subject pop light (-0.4 to 0.5)
    var bgDimming: Float = 0.08f,       // Subtle background darkening (0.0 to 0.55)
    var invertFocus: Boolean = false,

    // Lightroom Offline Manual Masking (3 Independent Layers)
    var masks: List<MaskLayer> = listOf(MaskLayer(), MaskLayer(), MaskLayer()),
    var activeMaskIndex: Int = 0,
    var showMaskOverlay: Boolean = false,

    // Geometry
    var rotationDegrees: Int = 0,
    var flipHorizontal: Boolean = false
) {
    fun deepCopy(): EditParams = copy(
        masks = masks.map { it.copy() }
    )

    fun applyGCamAutoPreset() {
        gcamHdr = 0.65f
        ambiance = 0.22f
        shadows = 0.24f
        highlights = -0.22f
        contrast = 0.12f
        vibrance = 0.18f
        popStructure = 0.26f
    }

    fun applyProPortraitPreset() {
        portraitEnabled = true
        apertureFStop = 1.6f
        bokehShape = 0
        bokehHighlight = 0.55f
        bokehVibrance = 0.20f
        edgeRefine = 0.78f
        depthFalloff = 0.60f
        subjectRelight = 0.14f
        bgDimming = 0.15f
    }

    fun reset() {
        gcamHdr = 0f; ambiance = 0f; exposure = 0f; contrast = 0f
        highlights = 0f; shadows = 0f; whites = 0f; blacks = 0f
        warmth = 0f; tint = 0f; saturation = 0f; vibrance = 0f
        popStructure = 0f; vignette = 0f; grain = 0f
        portraitEnabled = false; apertureFStop = 1.8f; bokehShape = 0
        bokehHighlight = 0.45f; bokehVibrance = 0.15f; edgeRefine = 0.72f
        depthFalloff = 0.55f; subjectRelight = 0.08f; bgDimming = 0.08f
        invertFocus = false
        masks.forEach { it.resetAll() }
        activeMaskIndex = 0
        showMaskOverlay = false
        rotationDegrees = 0
        flipHorizontal = false
    }
}
