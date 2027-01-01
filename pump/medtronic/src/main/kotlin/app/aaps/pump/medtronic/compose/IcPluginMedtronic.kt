package app.aaps.pump.medtronic.compose

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Icon for Medtronic Pump Plugin.
 *
 * Bounding box: (viewport: 24x24, ~90% width)
 *
 * @see IcPluginMedtronicPreview
 */
val IcPluginMedtronic: ImageVector by lazy {
    ImageVector.Builder(
        name = "IcPluginMedtronic",
        defaultWidth = 48.dp,
        defaultHeight = 48.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            fill = SolidColor(Color.Black),
            fillAlpha = 0.7f,
            stroke = null,
            strokeAlpha = 1.0f,
            strokeLineWidth = 1.0f,
            strokeLineCap = StrokeCap.Butt,
            strokeLineJoin = StrokeJoin.Miter,
            strokeLineMiter = 1.0f
        ) {
            moveTo(5.804f, 7.119f)
            lineTo(17.758f, 7.119f)
            lineTo(17.758f, 13.089f)
            lineTo(5.804f, 13.089f)
            close()
        }

        path(
            fill = SolidColor(Color.Black),
            fillAlpha = 1.0f,
            stroke = null,
            strokeAlpha = 1.0f,
            strokeLineWidth = 1.0f,
            strokeLineCap = StrokeCap.Butt,
            strokeLineJoin = StrokeJoin.Miter,
            strokeLineMiter = 1.0f
        ) {
            moveTo(11.15f, 15.994f)
            curveToRelative(0.014f, 0.009f, 0.004f, 0.071f, -0.005f, 0.085f)
            lineToRelative(-0.02f, 0.03f)
            curveToRelative(0.014f, 0.009f, -0.023f, 0.035f, -0.014f, 0.021f)
            lineToRelative(0.014f, -0.021f)
            lineToRelative(-1.229f, -0.742f)
            curveToRelative(0.05f, 0.54f, 0.5f, 0.965f, 1.053f, 0.965f)
            curveToRelative(0.413f, 0f, 0.768f, -0.239f, 0.944f, -0.584f)
            horizontalLineTo(11.15f)
            verticalLineTo(15.994f)
            close()
        }

        path(
            fill = SolidColor(Color.Black),
            fillAlpha = 1.0f,
            stroke = null,
            strokeAlpha = 1.0f,
            strokeLineWidth = 1.0f,
            strokeLineCap = StrokeCap.Butt,
            strokeLineJoin = StrokeJoin.Miter,
            strokeLineMiter = 1.0f
        ) {
            moveTo(18.496f, 14.669f)
            curveToRelative(0f, 0.428f, 0.262f, 0.795f, 0.633f, 0.951f)
            lineToRelative(-0.625f, -1.038f)
            curveToRelative(-0.002f, 0.029f, -0.008f, 0.057f, -0.008f, 0.087f)
            close()
        }

        path(
            fill = SolidColor(Color.Black),
            fillAlpha = 1.0f,
            stroke = null,
            strokeAlpha = 1.0f,
            strokeLineWidth = 1.0f,
            strokeLineCap = StrokeCap.Butt,
            strokeLineJoin = StrokeJoin.Miter,
            strokeLineMiter = 1.0f
        ) {
            moveTo(19.527f, 13.638f)
            curveToRelative(-0.467f, 0f, -0.858f, 0.314f, -0.984f, 0.741f)
            lineToRelative(0.857f, 1.308f)
            curveToRelative(0.042f, 0.005f, 0.084f, 0.013f, 0.128f, 0.013f)
            curveToRelative(0.044f, 0f, 0.086f, -0.008f, 0.128f, -0.013f)
            lineToRelative(0.857f, -1.308f)
            curveToRelative(-0.126f, -0.427f, -0.517f, -0.741f, -0.984f, -0.741f)
            close()
            moveTo(19.679f, 14.063f)
            lineToRelative(0.033f, 0.012f)
            lineToRelative(-0.064f, 0.176f)
            lineToRelative(-0.033f, -0.012f)
            lineTo(19.679f, 14.063f)
            close()
            moveTo(19.52f, 14.042f)
            horizontalLineToRelative(0.035f)
            verticalLineToRelative(0.188f)
            horizontalLineTo(19.52f)
            verticalLineTo(14.042f)
            close()
            moveTo(19.396f, 14.063f)
            lineToRelative(0.064f, 0.176f)
            lineToRelative(-0.033f, 0.012f)
            lineToRelative(-0.064f, -0.176f)
            lineTo(19.396f, 14.063f)
            close()
            moveTo(19.254f, 14.138f)
            lineToRelative(0.121f, 0.144f)
            lineToRelative(-0.027f, 0.023f)
            lineToRelative(-0.121f, -0.144f)
            lineTo(19.254f, 14.138f)
            close()
            moveTo(19.702f, 14.761f)
            verticalLineToRelative(0.13f)
            curveToRelative(0f, 0.036f, -0.029f, 0.065f, -0.065f, 0.065f)
            horizontalLineToRelative(-0.171f)
            curveToRelative(-0.036f, 0f, -0.065f, -0.029f, -0.065f, -0.065f)
            verticalLineToRelative(-0.13f)
            curveToRelative(0f, -0.014f, 0.007f, -0.026f, 0.015f, -0.036f)
            curveToRelative(-0.032f, -0.02f, -0.061f, -0.047f, -0.081f, -0.08f)
            curveToRelative(-0.072f, -0.115f, -0.04f, -0.265f, 0.071f, -0.335f)
            curveToRelative(0.111f, -0.07f, 0.26f, -0.033f, 0.332f, 0.083f)
            curveToRelative(0.068f, 0.109f, 0.04f, 0.248f, -0.058f, 0.322f)
            curveToRelative(-0.008f, 0.006f, 0f, 0.022f, 0f, 0.04f)
            close()
            moveTo(19.727f, 14.305f)
            lineToRelative(-0.027f, -0.023f)
            lineToRelative(0.121f, -0.144f)
            lineToRelative(0.027f, 0.023f)
            lineTo(19.727f, 14.305f)
            close()
        }

        path(
            fill = SolidColor(Color.Black),
            fillAlpha = 1.0f,
            stroke = null,
            strokeAlpha = 1.0f,
            strokeLineWidth = 1.0f,
            strokeLineCap = StrokeCap.Butt,
            strokeLineJoin = StrokeJoin.Miter,
            strokeLineMiter = 1.0f
        ) {
            moveTo(7.444f, 14.19f)
            curveToRelative(-0.586f, 0f, -1.063f, 0.477f, -1.063f, 1.063f)
            reflectiveCurveToRelative(0.477f, 1.063f, 1.063f, 1.063f)
            reflectiveCurveToRelative(1.063f, -0.477f, 1.063f, -1.063f)
            reflectiveCurveTo(8.03f, 14.19f, 7.444f, 14.19f)
            close()
            moveTo(7.155f, 15.571f)
            verticalLineToRelative(-0.222f)
            curveToRelative(-0.191f, 0f, -0.348f, 0.154f, -0.348f, 0.342f)
            curveToRelative(0f, 0.096f, 0.038f, 0.181f, 0.101f, 0.243f)
            curveToRelative(-0.143f, -0.082f, -0.24f, -0.236f, -0.24f, -0.414f)
            curveToRelative(0f, -0.267f, 0.22f, -0.479f, 0.488f, -0.479f)
            verticalLineToRelative(-0.222f)
            lineToRelative(0.401f, 0.376f)
            lineTo(7.155f, 15.571f)
            close()
            moveTo(8.247f, 15.04f)
            curveToRelative(0f, 0.038f, -0.01f, 0.073f, -0.03f, 0.106f)
            curveToRelative(-0.019f, 0.033f, -0.05f, 0.06f, -0.091f, 0.079f)
            curveToRelative(0.052f, 0.016f, 0.093f, 0.041f, 0.121f, 0.079f)
            curveToRelative(0.028f, 0.038f, 0.042f, 0.081f, 0.042f, 0.131f)
            curveToRelative(0f, 0.041f, -0.008f, 0.079f, -0.025f, 0.114f)
            curveToRelative(-0.018f, 0.035f, -0.039f, 0.062f, -0.064f, 0.081f)
            curveToRelative(-0.025f, 0.018f, -0.057f, 0.033f, -0.095f, 0.042f)
            curveToRelative(-0.039f, 0.01f, -0.085f, 0.015f, -0.141f, 0.015f)
            lineToRelative(-0.331f, 0f)
            verticalLineToRelative(-0.869f)
            horizontalLineToRelative(0.327f)
            curveToRelative(0.066f, 0f, 0.119f, 0.008f, 0.159f, 0.027f)
            curveToRelative(0.04f, 0.017f, 0.072f, 0.045f, 0.095f, 0.081f)
            curveToRelative(0.023f, 0.036f, 0.034f, 0.074f, 0.034f, 0.114f)
            close()
        }

        path(
            fill = SolidColor(Color.Black),
            fillAlpha = 1.0f,
            stroke = null,
            strokeAlpha = 1.0f,
            strokeLineWidth = 1.0f,
            strokeLineCap = StrokeCap.Butt,
            strokeLineJoin = StrokeJoin.Miter,
            strokeLineMiter = 1.0f
        ) {
            moveTo(19.43f, 14.347f)
            curveToRelative(-0.092f, 0.057f, -0.119f, 0.181f, -0.059f, 0.277f)
            curveToRelative(0.018f, 0.029f, 0.043f, 0.053f, 0.073f, 0.071f)
            lineToRelative(-0.008f, 0.015f)
            curveToRelative(0.01f, -0.006f, 0.019f, -0.013f, 0.031f, -0.013f)
            horizontalLineToRelative(0.171f)
            curveToRelative(0.006f, 0f, 0.01f, 0.005f, 0.015f, 0.006f)
            lineToRelative(-0.007f, -0.011f)
            curveToRelative(0.092f, -0.057f, 0.119f, -0.181f, 0.059f, -0.277f)
            curveToRelative(-0.06f, -0.095f, -0.183f, -0.126f, -0.275f, -0.068f)
            close()
        }

        path(
            fill = SolidColor(Color.Black),
            fillAlpha = 1.0f,
            stroke = null,
            strokeAlpha = 1.0f,
            strokeLineWidth = 1.0f,
            strokeLineCap = StrokeCap.Butt,
            strokeLineJoin = StrokeJoin.Miter,
            strokeLineMiter = 1.0f
        ) {
            moveTo(14.454f, 14.059f)
            curveToRelative(-0.681f, 0f, -1.236f, 0.551f, -1.236f, 1.229f)
            reflectiveCurveToRelative(0.554f, 1.229f, 1.236f, 1.229f)
            reflectiveCurveToRelative(1.236f, -0.551f, 1.236f, -1.229f)
            reflectiveCurveTo(15.136f, 14.059f, 14.454f, 14.059f)
            close()
            moveTo(14.454f, 16.492f)
            curveToRelative(-0.664f, 0f, -1.205f, -0.54f, -1.205f, -1.205f)
            reflectiveCurveToRelative(0.541f, -1.205f, 1.205f, -1.205f)
            reflectiveCurveToRelative(1.205f, 0.54f, 1.205f, 1.205f)
            reflectiveCurveTo(15.119f, 16.492f, 14.454f, 16.492f)
            close()
        }

        path(
            fill = SolidColor(Color.Black),
            fillAlpha = 1.0f,
            stroke = null,
            strokeAlpha = 1.0f,
            strokeLineWidth = 1.0f,
            strokeLineCap = StrokeCap.Butt,
            strokeLineJoin = StrokeJoin.Miter,
            strokeLineMiter = 1.0f
        ) {
            moveTo(10.949f, 14.207f)
            curveToRelative(-0.553f, 0f, -1.003f, 0.426f, -1.053f, 0.965f)
            lineToRelative(1.229f, -0.742f)
            lineToRelative(-0.014f, -0.021f)
            curveToRelative(-0.009f, -0.014f, 0.028f, 0.012f, 0.014f, 0.021f)
            lineToRelative(0.02f, 0.03f)
            curveToRelative(0.009f, 0.014f, 0.019f, 0.069f, 0.005f, 0.078f)
            verticalLineToRelative(0.24f)
            horizontalLineToRelative(0.736f)
            curveToRelative(-0.176f, -0.344f, -0.527f, -0.578f, -0.935f, -0.578f)
            close()
        }

        path(
            fill = SolidColor(Color.Black),
            fillAlpha = 1.0f,
            stroke = null,
            strokeAlpha = 1.0f,
            strokeLineWidth = 1.0f,
            strokeLineCap = StrokeCap.Butt,
            strokeLineJoin = StrokeJoin.Miter,
            strokeLineMiter = 1.0f
        ) {
            moveTo(11.15f, 14.863f)
            horizontalLineToRelative(-0.088f)
            verticalLineToRelative(-0.27f)
            lineTo(9.97f, 15.27f)
            lineToRelative(1.092f, 0.67f)
            verticalLineToRelative(-0.191f)
            verticalLineToRelative(-0.072f)
            verticalLineToRelative(-0.012f)
            horizontalLineToRelative(0.873f)
            curveToRelative(0.004f, -0.01f, 0.006f, -0.021f, 0.01f, -0.031f)
            verticalLineToRelative(-0.728f)
            curveToRelative(-0.005f, -0.014f, -0.008f, -0.029f, -0.013f, -0.043f)
            lineTo(11.15f, 14.863f)
            close()
            moveTo(10.954f, 15.534f)
            horizontalLineToRelative(-0.367f)
            verticalLineToRelative(-0.492f)
            horizontalLineToRelative(0.356f)
            verticalLineTo(15.1f)
            horizontalLineToRelative(-0.291f)
            verticalLineToRelative(0.151f)
            horizontalLineToRelative(0.272f)
            verticalLineToRelative(0.058f)
            horizontalLineToRelative(-0.272f)
            verticalLineToRelative(0.168f)
            horizontalLineToRelative(0.302f)
            verticalLineTo(15.534f)
            close()
            moveTo(11.514f, 15.15f)
            curveToRelative(0.019f, -0.039f, 0.047f, -0.067f, 0.083f, -0.087f)
            curveToRelative(0.036f, -0.02f, 0.076f, -0.03f, 0.12f, -0.03f)
            curveToRelative(0.049f, 0f, 0.091f, 0.012f, 0.124f, 0.038f)
            curveToRelative(0.034f, 0.025f, 0.057f, 0.06f, 0.07f, 0.105f)
            lineToRelative(-0.064f, 0.015f)
            curveToRelative(-0.011f, -0.036f, -0.028f, -0.062f, -0.049f, -0.078f)
            curveToRelative(-0.022f, -0.016f, -0.049f, -0.025f, -0.082f, -0.025f)
            curveToRelative(-0.038f, 0f, -0.069f, 0.009f, -0.095f, 0.027f)
            curveToRelative(-0.025f, 0.018f, -0.043f, 0.042f, -0.054f, 0.073f)
            curveToRelative(-0.01f, 0.03f, -0.016f, 0.062f, -0.016f, 0.094f)
            curveToRelative(0f, 0.042f, 0.006f, 0.078f, 0.019f, 0.11f)
            curveToRelative(0.012f, 0.031f, 0.031f, 0.054f, 0.057f, 0.07f)
            curveToRelative(0.025f, 0.016f, 0.054f, 0.023f, 0.083f, 0.023f)
            curveToRelative(0.036f, 0f, 0.067f, -0.01f, 0.093f, -0.032f)
            curveToRelative(0.025f, -0.021f, 0.043f, -0.052f, 0.052f, -0.093f)
            lineToRelative(0.065f, 0.016f)
            curveToRelative(-0.014f, 0.054f, -0.039f, 0.094f, -0.074f, 0.122f)
            curveToRelative(-0.035f, 0.028f, -0.078f, 0.042f, -0.13f, 0.042f)
            curveToRelative(-0.053f, 0f, -0.096f, -0.01f, -0.129f, -0.032f)
            curveToRelative(-0.033f, -0.021f, -0.058f, -0.053f, -0.076f, -0.093f)
            curveToRelative(-0.018f, -0.041f, -0.026f, -0.085f, -0.026f, -0.132f)
            curveToRelative(0f, -0.047f, 0.01f, -0.092f, 0.03f, -0.13f)
            close()
            moveTo(11.311f, 15.051f)
            curveToRelative(0.027f, 0.012f, 0.049f, 0.029f, 0.064f, 0.052f)
            curveToRelative(0.015f, 0.023f, 0.023f, 0.049f, 0.024f, 0.078f)
            lineToRelative(-0.062f, 0.005f)
            curveToRelative(-0.003f, -0.031f, -0.015f, -0.055f, -0.034f, -0.071f)
            curveToRelative(-0.019f, -0.016f, -0.048f, -0.024f, -0.086f, -0.024f)
            curveToRelative(-0.039f, 0f, -0.068f, 0.008f, -0.086f, 0.022f)
            curveToRelative(-0.018f, 0.015f, -0.027f, 0.032f, -0.027f, 0.052f)
            curveToRelative(0f, 0.018f, 0.006f, 0.032f, 0.019f, 0.043f)
            curveToRelative(0.013f, 0.012f, 0.045f, 0.024f, 0.098f, 0.035f)
            curveToRelative(0.053f, 0.012f, 0.089f, 0.023f, 0.109f, 0.032f)
            curveToRelative(0.028f, 0.013f, 0.049f, 0.03f, 0.063f, 0.05f)
            curveToRelative(0.014f, 0.021f, 0.021f, 0.043f, 0.021f, 0.07f)
            curveToRelative(0f, 0.026f, -0.008f, 0.051f, -0.023f, 0.074f)
            curveToRelative(-0.015f, 0.023f, -0.036f, 0.04f, -0.065f, 0.054f)
            curveToRelative(-0.028f, 0.013f, -0.06f, 0.019f, -0.095f, 0.019f)
            curveToRelative(-0.045f, 0f, -0.082f, -0.006f, -0.112f, -0.019f)
            curveToRelative(-0.03f, -0.013f, -0.054f, -0.032f, -0.071f, -0.058f)
            curveToRelative(-0.017f, -0.026f, -0.026f, -0.056f, -0.027f, -0.089f)
            lineToRelative(0.061f, -0.006f)
            curveToRelative(0.003f, 0.025f, 0.01f, 0.045f, 0.021f, 0.061f)
            curveToRelative(0.01f, 0.016f, 0.027f, 0.029f, 0.05f, 0.039f)
            curveToRelative(0.022f, 0.01f, 0.047f, 0.014f, 0.076f, 0.014f)
            curveToRelative(0.025f, 0f, 0.047f, -0.003f, 0.065f, -0.011f)
            curveToRelative(0.019f, -0.008f, 0.034f, -0.017f, 0.043f, -0.03f)
            curveToRelative(0.01f, -0.013f, 0.014f, -0.027f, 0.014f, -0.042f)
            curveToRelative(0f, -0.016f, -0.004f, -0.029f, -0.013f, -0.04f)
            curveToRelative(-0.009f, -0.012f, -0.024f, -0.021f, -0.045f, -0.029f)
            curveToRelative(-0.013f, -0.006f, -0.042f, -0.014f, -0.087f, -0.024f)
            curveToRelative(-0.045f, -0.011f, -0.077f, -0.021f, -0.095f, -0.031f)
            curveToRelative(-0.023f, -0.012f, -0.041f, -0.027f, -0.053f, -0.046f)
            curveToRelative(-0.011f, -0.018f, -0.017f, -0.039f, -0.017f, -0.061f)
            curveToRelative(0f, -0.025f, 0.007f, -0.048f, 0.021f, -0.069f)
            curveToRelative(0.014f, -0.021f, 0.034f, -0.038f, 0.062f, -0.05f)
            curveToRelative(0.027f, -0.011f, 0.057f, -0.016f, 0.09f, -0.016f)
            curveToRelative(0.033f, 0f, 0.066f, 0.006f, 0.094f, 0.018f)
            close()
        }

        path(
            fill = SolidColor(Color.Black),
            fillAlpha = 1.0f,
            stroke = null,
            strokeAlpha = 1.0f,
            strokeLineWidth = 1.0f,
            strokeLineCap = StrokeCap.Butt,
            strokeLineJoin = StrokeJoin.Miter,
            strokeLineMiter = 1.0f
        ) {
            moveTo(13.845f, 15.029f)
            curveToRelative(-0.008f, 0.042f, -0.02f, 0.084f, -0.035f, 0.125f)
            lineToRelative(-0.072f, 0.192f)
            horizontalLineToRelative(0.222f)
            lineToRelative(-0.069f, -0.181f)
            curveToRelative(-0.02f, -0.055f, -0.036f, -0.1f, -0.046f, -0.136f)
            close()
        }

        path(
            fill = SolidColor(Color.Black),
            fillAlpha = 1.0f,
            stroke = null,
            strokeAlpha = 1.0f,
            strokeLineWidth = 1.0f,
            strokeLineCap = StrokeCap.Butt,
            strokeLineJoin = StrokeJoin.Miter,
            strokeLineMiter = 1.0f
        ) {
            moveTo(14.454f, 14.225f)
            curveToRelative(-0.586f, 0f, -1.063f, 0.477f, -1.063f, 1.063f)
            curveToRelative(0f, 0.586f, 0.477f, 1.063f, 1.063f, 1.063f)
            reflectiveCurveToRelative(1.063f, -0.477f, 1.063f, -1.063f)
            curveToRelative(0f, -0.587f, -0.477f, -1.063f, -1.063f, -1.063f)
            close()
            moveTo(14.063f, 15.614f)
            lineToRelative(-0.077f, -0.198f)
            horizontalLineToRelative(-0.273f)
            lineToRelative(-0.072f, 0.198f)
            horizontalLineTo(13.55f)
            lineToRelative(0.25f, -0.654f)
            horizontalLineToRelative(0.093f)
            lineToRelative(0.268f, 0.654f)
            horizontalLineTo(14.063f)
            close()
            moveTo(14.685f, 15.57f)
            curveToRelative(-0.047f, 0.038f, -0.104f, 0.056f, -0.172f, 0.056f)
            curveToRelative(-0.07f, 0f, -0.128f, -0.014f, -0.172f, -0.043f)
            curveToRelative(-0.044f, -0.028f, -0.078f, -0.07f, -0.101f, -0.124f)
            curveToRelative(-0.024f, -0.055f, -0.035f, -0.113f, -0.035f, -0.175f)
            curveToRelative(0f, -0.069f, 0.013f, -0.128f, 0.039f, -0.178f)
            curveToRelative(0.026f, -0.051f, 0.063f, -0.09f, 0.111f, -0.116f)
            curveToRelative(0.048f, -0.026f, 0.101f, -0.039f, 0.159f, -0.039f)
            curveToRelative(0.065f, 0f, 0.121f, 0.016f, 0.164f, 0.05f)
            curveToRelative(0.045f, 0.033f, 0.076f, 0.079f, 0.093f, 0.14f)
            lineToRelative(-0.085f, 0.02f)
            curveToRelative(-0.015f, -0.047f, -0.038f, -0.082f, -0.066f, -0.103f)
            curveToRelative(-0.029f, -0.022f, -0.065f, -0.033f, -0.109f, -0.033f)
            curveToRelative(-0.05f, 0f, -0.092f, 0.012f, -0.126f, 0.036f)
            curveToRelative(-0.034f, 0.024f, -0.057f, 0.056f, -0.071f, 0.097f)
            curveToRelative(-0.014f, 0.04f, -0.021f, 0.082f, -0.021f, 0.125f)
            curveToRelative(0f, 0.056f, 0.008f, 0.104f, 0.025f, 0.146f)
            curveToRelative(0.016f, 0.041f, 0.041f, 0.072f, 0.076f, 0.092f)
            curveToRelative(0.034f, 0.021f, 0.071f, 0.031f, 0.111f, 0.031f)
            curveToRelative(0.048f, 0f, 0.089f, -0.014f, 0.123f, -0.042f)
            curveToRelative(0.034f, -0.027f, 0.057f, -0.069f, 0.068f, -0.124f)
            lineToRelative(0.087f, 0.022f)
            curveToRelative(-0.012f, 0.054f, -0.044f, 0.108f, -0.092f, 0.146f)
            close()
            moveTo(15.359f, 15.038f)
            horizontalLineToRelative(-0.216f)
            verticalLineToRelative(0.576f)
            horizontalLineToRelative(-0.087f)
            verticalLineToRelative(-0.576f)
            horizontalLineTo(14.84f)
            verticalLineToRelative(-0.077f)
            horizontalLineToRelative(0.519f)
            verticalLineTo(15.038f)
            close()
        }

        path(
            fill = SolidColor(Color.Black),
            fillAlpha = 1.0f,
            stroke = null,
            strokeAlpha = 1.0f,
            strokeLineWidth = 1.0f,
            strokeLineCap = StrokeCap.Butt,
            strokeLineJoin = StrokeJoin.Miter,
            strokeLineMiter = 1.0f
        ) {
            moveTo(22.596f, 6.816f)
            curveToRelative(-0.007f, 0f, -0.013f, 0.002f, -0.02f, 0.002f)
            curveToRelative(-0.072f, -0.822f, -0.763f, -1.469f, -1.604f, -1.469f)
            horizontalLineTo(4.566f)
            curveToRelative(-0.889f, 0f, -1.611f, 0.722f, -1.611f, 1.611f)
            verticalLineToRelative(6.544f)
            horizontalLineTo(1.548f)
            curveToRelative(-0.192f, 0f, -0.348f, 0.156f, -0.348f, 0.348f)
            verticalLineToRelative(4.439f)
            curveToRelative(0f, 0.192f, 0.156f, 0.348f, 0.348f, 0.348f)
            horizontalLineToRelative(2.006f)
            curveToRelative(0.081f, 0.003f, 0.231f, -0.043f, 0.395f, -0.113f)
            curveToRelative(0.19f, 0.079f, 0.398f, 0.123f, 0.617f, 0.123f)
            horizontalLineToRelative(16.405f)
            curveToRelative(0.889f, 0f, 1.611f, -0.722f, 1.611f, -1.611f)
            verticalLineToRelative(-2.498f)
            curveToRelative(0.004f, 0f, 0.008f, 0.001f, 0.013f, 0.001f)
            curveToRelative(0.127f, 0f, 0.197f, -0.642f, 0.197f, -0.702f)
            lineTo(22.8f, 7.414f)
            curveToRelative(0f, -0.06f, -0.077f, -0.598f, -0.204f, -0.598f)
            close()
            moveTo(7.444f, 16.457f)
            curveToRelative(-0.664f, 0f, -1.205f, -0.54f, -1.205f, -1.205f)
            reflectiveCurveToRelative(0.541f, -1.205f, 1.205f, -1.205f)
            reflectiveCurveToRelative(1.205f, 0.54f, 1.205f, 1.205f)
            reflectiveCurveTo(8.108f, 16.457f, 7.444f, 16.457f)
            close()
            moveTo(10.949f, 16.475f)
            curveToRelative(-0.664f, 0f, -1.205f, -0.54f, -1.205f, -1.205f)
            reflectiveCurveToRelative(0.541f, -1.205f, 1.205f, -1.205f)
            reflectiveCurveToRelative(1.205f, 0.54f, 1.205f, 1.205f)
            reflectiveCurveTo(11.614f, 16.475f, 10.949f, 16.475f)
            close()
            moveTo(14.454f, 16.716f)
            curveToRelative(-0.791f, 0f, -1.435f, -0.641f, -1.435f, -1.428f)
            curveToRelative(0f, -0.787f, 0.644f, -1.428f, 1.435f, -1.428f)
            reflectiveCurveToRelative(1.435f, 0.641f, 1.435f, 1.428f)
            curveToRelative(0f, 0.787f, -0.644f, 1.428f, -1.435f, 1.428f)
            close()
            moveTo(18.068f, 13.249f)
            curveToRelative(0f, 0.105f, -0.085f, 0.19f, -0.19f, 0.19f)
            horizontalLineTo(5.683f)
            curveToRelative(-0.104f, 0f, -0.189f, -0.085f, -0.189f, -0.19f)
            verticalLineTo(6.96f)
            curveToRelative(0f, -0.104f, 0.085f, -0.189f, 0.189f, -0.189f)
            horizontalLineToRelative(12.195f)
            curveToRelative(0.105f, 0f, 0.19f, 0.085f, 0.19f, 0.189f)
            verticalLineTo(13.249f)
            close()
            moveTo(20.712f, 14.317f)
            curveToRelative(0.033f, 0.112f, 0.052f, 0.23f, 0.052f, 0.352f)
            curveToRelative(0f, 0.599f, -0.429f, 1.1f, -0.996f, 1.213f)
            lineToRelative(-0.143f, 0.236f)
            curveToRelative(-0.016f, 0.024f, -0.047f, 0.03f, -0.071f, 0.015f)
            curveToRelative(-0.011f, 0.005f, -0.022f, 0.008f, -0.035f, 0.008f)
            curveToRelative(-0.01f, 0f, -0.019f, -0.004f, -0.028f, -0.007f)
            curveToRelative(-0.023f, 0.009f, -0.049f, 0.004f, -0.063f, -0.017f)
            lineToRelative(-0.142f, -0.236f)
            curveToRelative(-0.567f, -0.112f, -0.997f, -0.613f, -0.997f, -1.213f)
            curveToRelative(0f, -0.124f, 0.019f, -0.243f, 0.053f, -0.356f)
            lineToRelative(-0.245f, -0.407f)
            curveToRelative(-0.016f, -0.024f, -0.019f, -0.026f, -0.019f, -0.026f)
            lineToRelative(0.052f, -0.034f)
            curveToRelative(0.024f, -0.016f, 0.057f, -0.009f, 0.073f, 0.015f)
            lineToRelative(0.196f, 0.3f)
            curveToRelative(0.194f, -0.429f, 0.626f, -0.729f, 1.127f, -0.729f)
            curveToRelative(0.501f, 0f, 0.933f, 0.3f, 1.127f, 0.729f)
            lineToRelative(0.196f, -0.3f)
            curveToRelative(0.016f, -0.024f, 0.049f, -0.031f, 0.073f, -0.015f)
            lineToRelative(0.052f, 0.034f)
            lineToRelative(-0.248f, 0.413f)
            close()
            moveTo(20.923f, 10.515f)
            curveToRelative(-0.024f, 0.016f, -0.057f, 0.009f, -0.073f, -0.015f)
            lineToRelative(-0.227f, -0.346f)
            curveToRelative(-0.19f, 0.417f, -0.609f, 0.708f, -1.096f, 0.708f)
            curveToRelative(-0.487f, 0f, -0.907f, -0.291f, -1.096f, -0.708f)
            lineToRelative(-0.227f, 0.346f)
            curveToRelative(-0.016f, 0.024f, -0.049f, 0.031f, -0.073f, 0.015f)
            lineToRelative(-0.052f, -0.034f)
            lineToRelative(0.293f, -0.485f)
            curveToRelative(-0.032f, -0.108f, -0.05f, -0.221f, -0.05f, -0.339f)
            curveToRelative(0f, -0.583f, 0.416f, -1.07f, 0.967f, -1.181f)
            lineToRelative(0.14f, -0.232f)
            curveToRelative(0.014f, -0.021f, 0.04f, -0.026f, 0.063f, -0.017f)
            curveToRelative(0.009f, -0.003f, 0.018f, -0.007f, 0.028f, -0.007f)
            curveToRelative(0.012f, 0f, 0.024f, 0.004f, 0.035f, 0.008f)
            curveToRelative(0.024f, -0.015f, 0.056f, -0.008f, 0.071f, 0.016f)
            lineToRelative(0.14f, 0.232f)
            curveToRelative(0.551f, 0.111f, 0.967f, 0.598f, 0.967f, 1.181f)
            curveToRelative(0f, 0.118f, -0.018f, 0.232f, -0.049f, 0.339f)
            lineToRelative(0.293f, 0.485f)
            lineToRelative(-0.052f, 0.034f)
            close()
        }

        path(
            fill = SolidColor(Color.Black),
            fillAlpha = 1.0f,
            stroke = null,
            strokeAlpha = 1.0f,
            strokeLineWidth = 1.0f,
            strokeLineCap = StrokeCap.Butt,
            strokeLineJoin = StrokeJoin.Miter,
            strokeLineMiter = 1.0f
        ) {
            moveTo(7.948f, 15.285f)
            horizontalLineToRelative(-0.2f)
            verticalLineToRelative(0.3f)
            horizontalLineToRelative(0.216f)
            curveToRelative(0.038f, 0f, 0.063f, -0.002f, 0.079f, -0.005f)
            curveToRelative(0.025f, -0.005f, 0.049f, -0.012f, 0.066f, -0.023f)
            curveToRelative(0.018f, -0.012f, 0.033f, -0.028f, 0.044f, -0.049f)
            curveToRelative(0.012f, -0.022f, 0.018f, -0.046f, 0.018f, -0.074f)
            curveToRelative(0f, -0.031f, -0.008f, -0.06f, -0.026f, -0.084f)
            curveToRelative(-0.017f, -0.024f, -0.04f, -0.041f, -0.069f, -0.051f)
            curveToRelative(-0.029f, -0.01f, -0.072f, -0.015f, -0.128f, -0.015f)
            close()
        }

        path(
            fill = SolidColor(Color.Black),
            fillAlpha = 1.0f,
            stroke = null,
            strokeAlpha = 1.0f,
            strokeLineWidth = 1.0f,
            strokeLineCap = StrokeCap.Butt,
            strokeLineJoin = StrokeJoin.Miter,
            strokeLineMiter = 1.0f
        ) {
            moveTo(19.378f, 9.577f)
            lineTo(19.519f, 9.823f)
            lineTo(19.802f, 9.811f)
            lineTo(19.532f, 9.34f)
            close()
        }

        path(
            fill = SolidColor(Color.Black),
            fillAlpha = 1.0f,
            stroke = null,
            strokeAlpha = 1.0f,
            strokeLineWidth = 1.0f,
            strokeLineCap = StrokeCap.Butt,
            strokeLineJoin = StrokeJoin.Miter,
            strokeLineMiter = 1.0f
        ) {
            moveTo(19.926f, 15.619f)
            curveToRelative(0.371f, -0.156f, 0.632f, -0.523f, 0.632f, -0.95f)
            curveToRelative(0f, -0.029f, -0.006f, -0.055f, -0.008f, -0.083f)
            lineToRelative(-0.624f, 1.033f)
            close()
        }

        path(
            fill = SolidColor(Color.Black),
            fillAlpha = 1.0f,
            stroke = null,
            strokeAlpha = 1.0f,
            strokeLineWidth = 1.0f,
            strokeLineCap = StrokeCap.Butt,
            strokeLineJoin = StrokeJoin.Miter,
            strokeLineMiter = 1.0f
        ) {
            moveTo(19.527f, 8.594f)
            curveToRelative(-0.027f, 0f, -0.053f, 0.006f, -0.08f, 0.008f)
            lineToRelative(-0.919f, 1.403f)
            curveToRelative(0.145f, 0.414f, 0.536f, 0.714f, 0.999f, 0.714f)
            reflectiveCurveToRelative(0.854f, -0.3f, 1f, -0.714f)
            lineToRelative(-0.919f, -1.403f)
            curveToRelative(-0.027f, -0.002f, -0.053f, -0.009f, -0.08f, -0.009f)
            close()
            moveTo(19.853f, 9.868f)
            lineToRelative(-0.349f, 0.016f)
            lineToRelative(-0.199f, 0.108f)
            curveToRelative(-0.005f, 0.002f, -0.009f, 0.004f, -0.014f, 0.004f)
            curveToRelative(-0.011f, 0f, -0.021f, -0.006f, -0.026f, -0.016f)
            lineToRelative(-0.148f, -0.272f)
            curveToRelative(-0.003f, -0.008f, -0.004f, -0.016f, -0.002f, -0.024f)
            curveToRelative(0.002f, -0.008f, 0.007f, -0.014f, 0.014f, -0.018f)
            lineToRelative(0.191f, -0.104f)
            curveToRelative(0.001f, -0.001f, -0.001f, -0.002f, 0f, -0.003f)
            lineToRelative(0.19f, -0.293f)
            curveToRelative(0.006f, -0.009f, 0.013f, -0.013f, 0.026f, -0.014f)
            curveToRelative(0.01f, 0f, 0.02f, 0.006f, 0.025f, 0.015f)
            lineToRelative(0.319f, 0.556f)
            curveToRelative(0.005f, 0.009f, 0.005f, 0.02f, 0f, 0.029f)
            curveToRelative(-0.005f, 0.009f, -0.014f, 0.014f, -0.025f, 0.015f)
            close()
            moveTo(19.959f, 9.402f)
            curveToRelative(0.055f, 0.126f, 0.052f, 0.295f, 0.025f, 0.288f)
            curveToRelative(0.029f, -0.212f, -0.055f, -0.386f, -0.229f, -0.496f)
            curveToRelative(0.013f, 0.009f, 0.147f, 0.108f, 0.204f, 0.237f)
            close()
            moveTo(19.868f, 9.448f)
            curveToRelative(0.042f, 0.095f, 0.04f, 0.235f, 0.012f, 0.232f)
            curveToRelative(0.025f, -0.194f, -0.043f, -0.309f, -0.194f, -0.401f)
            curveToRelative(0.016f, 0.013f, 0.14f, 0.102f, 0.182f, 0.199f)
            close()
        }

        path(
            fill = SolidColor(Color.Black),
            fillAlpha = 1.0f,
            stroke = null,
            strokeAlpha = 1.0f,
            strokeLineWidth = 1.0f,
            strokeLineCap = StrokeCap.Butt,
            strokeLineJoin = StrokeJoin.Miter,
            strokeLineMiter = 1.0f
        ) {
            moveTo(19.874f, 8.658f)
            lineToRelative(0.7f, 1.159f)
            curveToRelative(0.008f, -0.052f, 0.016f, -0.105f, 0.016f, -0.16f)
            curveToRelative(0f, -0.464f, -0.3f, -0.855f, -0.716f, -0.999f)
            close()
        }

        path(
            fill = SolidColor(Color.Black),
            fillAlpha = 1.0f,
            stroke = null,
            strokeAlpha = 1.0f,
            strokeLineWidth = 1.0f,
            strokeLineCap = StrokeCap.Butt,
            strokeLineJoin = StrokeJoin.Miter,
            strokeLineMiter = 1.0f
        ) {
            moveTo(8.054f, 14.933f)
            curveToRelative(-0.025f, -0.008f, -0.07f, -0.012f, -0.132f, -0.012f)
            horizontalLineTo(7.748f)
            verticalLineToRelative(0.262f)
            horizontalLineToRelative(0.188f)
            curveToRelative(0.051f, 0f, 0.087f, -0.004f, 0.109f, -0.01f)
            curveToRelative(0.029f, -0.01f, 0.051f, -0.023f, 0.067f, -0.044f)
            curveToRelative(0.015f, -0.021f, 0.022f, -0.045f, 0.022f, -0.075f)
            curveToRelative(0f, -0.029f, -0.007f, -0.055f, -0.021f, -0.076f)
            curveToRelative(-0.014f, -0.02f, -0.033f, -0.036f, -0.059f, -0.043f)
            close()
        }

        path(
            fill = SolidColor(Color.Black),
            fillAlpha = 1.0f,
            stroke = null,
            strokeAlpha = 1.0f,
            strokeLineWidth = 1.0f,
            strokeLineCap = StrokeCap.Butt,
            strokeLineJoin = StrokeJoin.Miter,
            strokeLineMiter = 1.0f
        ) {
            val a = -0.4779f
            val b = -0.8784f
            val c = 0.8784f
            val d = -0.4779f
            val e = 19.9636f
            val f = 31.4124f

            fun transform(x: Float, y: Float): Pair<Float, Float> {
                val xp = a * x + c * y + e
                val yp = b * x + d * y + f
                return xp to yp
            }

            val p1 = transform(19.192f, 9.687f)
            val p2 = transform(19.442f, 9.687f)
            val p3 = transform(19.442f, 9.860f)
            val p4 = transform(19.192f, 9.860f)

            moveTo(p1.first, p1.second)
            lineTo(p2.first, p2.second)
            lineTo(p3.first, p3.second)
            lineTo(p4.first, p4.second)
            close()
        }

        path(
            fill = SolidColor(Color.Black),
            fillAlpha = 1.0f,
            stroke = null,
            strokeAlpha = 1.0f,
            strokeLineWidth = 1.0f,
            strokeLineCap = StrokeCap.Butt,
            strokeLineJoin = StrokeJoin.Miter,
            strokeLineMiter = 1.0f
        ) {
            moveTo(18.464f, 9.657f)
            curveToRelative(0f, 0.055f, 0.008f, 0.107f, 0.016f, 0.16f)
            lineToRelative(0.7f, -1.159f)
            curveToRelative(-0.416f, -0.144f, -0.717f, 0.247f, -0.717f, 0.711f)
            close()
        }
    }.build()
}
