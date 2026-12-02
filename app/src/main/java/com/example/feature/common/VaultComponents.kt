package com.example.feature.common

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.core.common.PersianFormatter
import com.example.core.keymanagement.PasswordStrengthEvaluator
import com.example.ui.theme.VaultAmberWarning
import com.example.ui.theme.VaultSuccessGreen

/**
 * Custom geometric Vaultora Emblem Logo rendered in Compose Canvas.
 */
@Composable
fun VaultoraEmblemLogo(
    size: Dp = 84.dp,
    modifier: Modifier = Modifier
) {
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val surface = MaterialTheme.colorScheme.surface

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(
                Brush.radialGradient(
                    colors = listOf(
                        primary.copy(alpha = 0.22f),
                        surface.copy(alpha = 0.9f)
                    )
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(size * 0.72f)) {
            val w = this.size.width
            val h = this.size.height
            val shieldPath = Path().apply {
                moveTo(w * 0.5f, h * 0.06f)
                lineTo(w * 0.88f, h * 0.22f)
                lineTo(w * 0.84f, h * 0.58f)
                quadraticTo(w * 0.78f, h * 0.84f, w * 0.5f, h * 0.95f)
                quadraticTo(w * 0.22f, h * 0.84f, w * 0.16f, h * 0.58f)
                lineTo(w * 0.12f, h * 0.22f)
                close()
            }
            drawPath(
                path = shieldPath,
                color = secondary.copy(alpha = 0.85f),
                style = Stroke(width = w * 0.06f, cap = StrokeCap.Round)
            )
            drawCircle(
                color = primary,
                radius = w * 0.20f,
                center = Offset(w * 0.5f, h * 0.50f),
                style = Stroke(width = w * 0.055f)
            )
            drawCircle(
                color = primary,
                radius = w * 0.075f,
                center = Offset(w * 0.5f, h * 0.50f)
            )
        }
    }
}

@Composable
fun SecurePasswordTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    testTag: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isError: Boolean = false
) {
    var visible by remember { mutableStateOf(false) }

    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        enabled = enabled,
        isError = isError,
        singleLine = true,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        trailingIcon = {
            IconButton(
                onClick = { visible = !visible },
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("${testTag}_toggle_visibility")
            ) {
                Icon(
                    imageVector = if (visible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                    contentDescription = if (visible) "مخفی کردن رمز" else "نمایش موقت رمز",
                    tint = MaterialTheme.colorScheme.secondary
                )
            }
        },
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = MaterialTheme.colorScheme.outline,
            focusedLabelColor = MaterialTheme.colorScheme.primary,
            cursorColor = MaterialTheme.colorScheme.primary
        ),
        shape = RoundedCornerShape(16.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag(testTag)
    )
}

@Composable
fun PasswordStrengthIndicator(
    evaluation: PasswordStrengthEvaluator.EvaluationResult,
    modifier: Modifier = Modifier
) {
    val activeSegments = evaluation.level.scoreOutOf4
    val targetColor: Color = when (evaluation.level) {
        PasswordStrengthEvaluator.StrengthLevel.TOO_SHORT,
        PasswordStrengthEvaluator.StrengthLevel.VERY_WEAK -> MaterialTheme.colorScheme.error
        PasswordStrengthEvaluator.StrengthLevel.FAIR -> VaultAmberWarning
        PasswordStrengthEvaluator.StrengthLevel.STRONG,
        PasswordStrengthEvaluator.StrengthLevel.VERY_STRONG -> VaultSuccessGreen
    }
    val barColor by animateColorAsState(targetValue = targetColor, label = "strengthColor")

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            for (i in 1..4) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(5.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(
                            if (i <= activeSegments) barColor
                            else MaterialTheme.colorScheme.surfaceVariant
                        )
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "قدرت رمز: ${evaluation.level.labelFa}",
                style = MaterialTheme.typography.labelSmall,
                color = barColor
            )
        }
        Text(
            text = PersianFormatter.toPersianDigits(evaluation.feedbackFa),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
fun VaultFeedbackBanner(
    message: String,
    isError: Boolean,
    modifier: Modifier = Modifier
) {
    val accent = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val bg = if (isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = bg.copy(alpha = 0.65f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.5f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = if (isError) Icons.Outlined.WarningAmber else Icons.Filled.CheckCircle,
                contentDescription = null,
                tint = accent
            )
            Text(
                text = PersianFormatter.toPersianDigits(message),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}
