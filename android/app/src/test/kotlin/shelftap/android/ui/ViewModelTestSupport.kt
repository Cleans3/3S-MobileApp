package shelftap.android.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/**
 * Tracks ViewModels created in a unit test and clears them (cancelling `viewModelScope` and joining
 * child coroutines) before `Dispatchers.resetMain()` runs, so no background OkHttp callback or timer
 * touches `Dispatchers.Main` concurrently with tearDown or the next test's setUp.
 */
internal class TestViewModels {
    private val created = mutableListOf<ViewModel>()

    fun <T : ViewModel> track(vm: T): T = vm.also { created += it }

    fun clearAndJoin() {
        val vms = created.toList()
        created.clear()
        if (vms.isEmpty()) return
        val children = vms.flatMap { vm -> vm.viewModelScope.coroutineContext[Job]?.children?.toList().orEmpty() }
        val store = ViewModelStore()
        vms.forEachIndexed { i, vm -> store.put("vm-$i", vm) }
        store.clear()
        if (children.isNotEmpty()) {
            runBlocking { withTimeout(5_000) { children.joinAll() } }
        }
    }
}
