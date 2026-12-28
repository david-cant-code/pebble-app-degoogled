package com.anopticlabs.gravel.ui

import androidx.compose.runtime.Composable

/**
 * Asks the keyboard of every text field in [content], dialogs included, not to learn from what is
 * typed there (`IME_FLAG_NO_PERSONALIZED_LEARNING`); a keyboard that ignores the flag still learns.
 */
@Composable
expect fun NoKeyboardLearning(content: @Composable () -> Unit)
