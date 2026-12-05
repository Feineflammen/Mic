package de.feineflammen.mic.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
import de.feineflammen.mic.MainViewModel
import java.io.File

@Composable
fun MicRoot(vm: MainViewModel = viewModel()) {
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    AnimatedContent(
        targetState = editing,
        transitionSpec = {
            val dir = if (targetState != null) 1 else -1
            (fadeIn(tween(220)) + slideInHorizontally(tween(260)) { dir * it / 6 }) togetherWith fadeOut(tween(150))
        },
        label = "nav",
    ) { path ->
        if (path == null) {
            HomeScreen(vm, onOpen = { editing = it.file.absolutePath })
        } else {
            EditorScreen(vm, File(path), onBack = { editing = null })
        }
    }
}
