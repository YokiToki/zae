package io.github.yokitoki.zae.tv.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.yokitoki.zae.shared.design.zaeTokens

/**
 * Фокусируемый элемент интерфейса Android TV.
 *
 * На телевизоре нет курсора мыши: единственный способ указать на элемент —
 * пульт (D-pad). Поэтому каждый интерактивный элемент обязан:
 *
 * * получать фокус с клавиатуры (`focusable`);
 * * явно показывать, что он в фокусе: рамка, цвет и небольшое увеличение;
 * * обрабатывать «OK» (Enter, NumPadEnter, DirectionCenter) как нажатие.
 *
 * Компонент общий для всех экранов приложения: правило показа фокуса
 * задано один раз, а не в каждом экране отдельно.
 *
 * @param onActivate действие по «OK».
 * @param modifier модификатор макета.
 * @param enabled доступен ли элемент.
 * @param onFocused вызывается, когда элемент получил фокус.
 * @param focusRequester запросчик фокуса: через него экран может вернуть
 *   фокус на элемент (например, после отзыва разрешения VPN).
 * @param shape форма элемента.
 * @param backgroundColor цвет заливки элемента; по умолчанию элемент
 *   прозрачный, а в фокусе подсвечивается мягким акцентом.
 * @param content содержимое элемента; получает признак фокуса, чтобы
 *   содержимое могло подчеркнуть своё состояние.
 */
@Composable
fun TvFocusable(
    onActivate: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onFocused: () -> Unit = {},
    focusRequester: FocusRequester? = null,
    shape: Shape = RoundedCornerShape(16.dp),
    backgroundColor: Color? = null,
    content: @Composable (Boolean) -> Unit,
) {
    val tokens = zaeTokens()
    var focused by remember { mutableStateOf(false) }

    // Увеличение при фокусе — часть явной индикации: на телевизоре
    // выбранный элемент должен отличаться от соседей и на расстоянии.
    val scale by animateFloatAsState(
        targetValue = if (focused) TvFocusDefaults.FocusedScale else 1f,
        label = "tvFocusScale",
    )

    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .then(
                if (focusRequester != null) {
                    Modifier.focusRequester(focusRequester)
                } else {
                    Modifier
                },
            )
            .onFocusChanged { state ->
                val nowFocused = state.isFocused
                if (nowFocused != focused) {
                    focused = nowFocused
                    if (nowFocused) {
                        onFocused()
                    }
                }
            }
            .focusable(enabled = enabled)
            .onKeyEvent { event ->
                if (!enabled || event.type != KeyEventType.KeyDown) {
                    return@onKeyEvent false
                }
                when (event.key) {
                    Key.Enter,
                    Key.NumPadEnter,
                    Key.DirectionCenter,
                    -> {
                        onActivate()
                        true
                    }

                    else -> false
                }
            }
            .heightIn(min = tokens.sizes.touchTargetSize)
            .clip(shape)
            .background(
                when {
                    backgroundColor != null -> backgroundColor
                    focused -> tokens.colors.accentSoft.copy(alpha = 0.35f)
                    else -> Color.Transparent
                },
            )
            .border(
                width = if (focused) TvFocusDefaults.FocusedBorderWidth else TvFocusDefaults.BorderWidth,
                color = if (focused) tokens.colors.primary else tokens.colors.border,
                shape = shape,
            ),
    ) {
        content(focused)
    }
}

/**
 * Параметры показа фокуса на телевизоре.
 *
 * Значения вынесены отдельно, чтобы их можно было проверить: без
 * явной рамки и увеличения выбранный элемент не отличить от соседей.
 */
internal object TvFocusDefaults {

    /** Толщина рамки элемента в фокусе. */
    val FocusedBorderWidth: Dp = 3.dp

    /** Толщина рамки элемента вне фокуса. */
    val BorderWidth: Dp = 1.dp

    /** Увеличение элемента в фокусе. */
    const val FocusedScale = 1.04f
}
