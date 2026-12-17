package dev.dettmer.simplenotes.utils

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking

/**
 * ViewModels eines Tests. [stop] gehört vor `Dispatchers.resetMain()`: Was dann noch auf IO läuft, käme ohne Main
 * zurück, und kotlinx-coroutines-test meldet das im nächsten `runTest` irgendeiner Klasse.
 */
class OpenViewModels {
    private val opened = mutableListOf<ViewModel>()

    fun <T : ViewModel> add(vm: T): T = vm.also { opened += it }

    fun stop() = runBlocking { opened.forEach { it.viewModelScope.coroutineContext.job.cancelAndJoin() } }
}
