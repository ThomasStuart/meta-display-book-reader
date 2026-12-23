package com.lensdefine.reader.hud

import com.meta.wearable.dat.core.types.DatResult
import com.meta.wearable.dat.display.Display
import com.meta.wearable.dat.display.types.DisplayError
import com.meta.wearable.dat.display.views.ActionRole
import com.meta.wearable.dat.display.views.ButtonGroupAlignment
import com.meta.wearable.dat.display.views.ButtonStyle
import com.meta.wearable.dat.display.views.Direction
import com.meta.wearable.dat.display.views.FlexBoxBackground
import com.meta.wearable.dat.display.views.TextColor
import com.meta.wearable.dat.display.views.TextStyle

/**
 * Translates [ReaderHudState] into pure-black (transparent additive lens) FlexBox layouts
 * pushed to the Meta Ray-Ban Display 600x600 right-eye HUD via [Display.sendContent].
 *
 * Because hardware Back events are not forwarded, every state includes explicit action buttons.
 */
object HudRenderer {

    suspend fun render(
        display: Display,
        state: ReaderHudState,
        actions: HudActions,
    ): DatResult<Boolean, DisplayError> {
        if (state is ReaderHudState.Disconnected) {
            return display.clearDisplay()
        }

        return display.sendContent {
            flexBox(
                direction = Direction.COLUMN,
                gap = 16,
                background = FlexBoxBackground.NONE,
            ) {
                when (state) {
                    ReaderHudState.Disconnected -> Unit

                    ReaderHudState.Ready -> {
                        text(
                            content = "LensDefine",
                            style = TextStyle.HEADING,
                            color = TextColor.PRIMARY,
                        )
                        text(
                            content = "Point at a word, then pinch Define",
                            style = TextStyle.META,
                            color = TextColor.SECONDARY,
                        )
                        buttonGroup(alignment = ButtonGroupAlignment.CENTER) {
                            button(
                                label = "Define",
                                style = ButtonStyle.PRIMARY,
                                onClick = actions.onDefine,
                                actionRole = ActionRole.PRIMARY,
                            )
                        }
                    }

                    ReaderHudState.Capturing -> {
                        text(
                            content = "Capturing...",
                            style = TextStyle.HEADING,
                            color = TextColor.PRIMARY,
                        )
                        text(
                            content = "Hold finger steady on word",
                            style = TextStyle.META,
                            color = TextColor.SECONDARY,
                        )
                        buttonGroup(alignment = ButtonGroupAlignment.CENTER) {
                            button(
                                label = "Done",
                                style = ButtonStyle.OUTLINE,
                                onClick = actions.onDone,
                                actionRole = ActionRole.PRIMARY,
                            )
                        }
                    }

                    ReaderHudState.Processing -> {
                        text(
                            content = "Looking up...",
                            style = TextStyle.HEADING,
                            color = TextColor.PRIMARY,
                        )
                        text(
                            content = "Reading pointed word",
                            style = TextStyle.META,
                            color = TextColor.SECONDARY,
                        )
                        buttonGroup(alignment = ButtonGroupAlignment.CENTER) {
                            button(
                                label = "Done",
                                style = ButtonStyle.OUTLINE,
                                onClick = actions.onDone,
                                actionRole = ActionRole.PRIMARY,
                            )
                        }
                    }

                    is ReaderHudState.Definition -> {
                        text(
                            content = state.word,
                            style = TextStyle.HEADING,
                            color = TextColor.PRIMARY,
                        )
                        if (state.partOfSpeech.isNotBlank()) {
                            text(
                                content = state.partOfSpeech,
                                style = TextStyle.META,
                                color = TextColor.SECONDARY,
                            )
                        }
                        text(
                            content = state.summary,
                            style = TextStyle.BODY,
                            color = TextColor.PRIMARY,
                        )
                        buttonGroup(alignment = ButtonGroupAlignment.CENTER) {
                            button(
                                label = "Done",
                                style = ButtonStyle.PRIMARY,
                                onClick = actions.onDone,
                                actionRole = ActionRole.PRIMARY,
                            )
                            button(
                                label = "Voice Fix",
                                style = ButtonStyle.SECONDARY,
                                onClick = actions.onVoiceFix,
                            )
                            button(
                                label = "Retry",
                                style = ButtonStyle.OUTLINE,
                                onClick = actions.onRetry,
                            )
                        }
                    }

                    ReaderHudState.ListeningVoiceFix -> {
                        text(
                            content = "Voice Fix",
                            style = TextStyle.HEADING,
                            color = TextColor.PRIMARY,
                        )
                        text(
                            content = "Say the word clearly...",
                            style = TextStyle.BODY,
                            color = TextColor.SECONDARY,
                        )
                        buttonGroup(alignment = ButtonGroupAlignment.CENTER) {
                            button(
                                label = "Done",
                                style = ButtonStyle.PRIMARY,
                                onClick = actions.onDone,
                                actionRole = ActionRole.PRIMARY,
                            )
                            button(
                                label = "Retry",
                                style = ButtonStyle.OUTLINE,
                                onClick = actions.onRetry,
                            )
                        }
                    }

                    is ReaderHudState.Error -> {
                        text(
                            content = "Couldn't read word",
                            style = TextStyle.HEADING,
                            color = TextColor.PRIMARY,
                        )
                        text(
                            content = state.message,
                            style = TextStyle.BODY,
                            color = TextColor.SECONDARY,
                        )
                        buttonGroup(alignment = ButtonGroupAlignment.CENTER) {
                            button(
                                label = "Retry",
                                style = ButtonStyle.PRIMARY,
                                onClick = actions.onRetry,
                                actionRole = ActionRole.PRIMARY,
                            )
                            button(
                                label = "Voice Fix",
                                style = ButtonStyle.SECONDARY,
                                onClick = actions.onVoiceFix,
                            )
                            button(
                                label = "Done",
                                style = ButtonStyle.OUTLINE,
                                onClick = actions.onDone,
                            )
                        }
                    }
                }
            }
        }
    }
}
