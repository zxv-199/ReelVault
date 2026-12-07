package com.github.avbox.osc.net

import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.util.KVKeys
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.SearchSettingsState

object SearchHelper {

    @JvmStatic
    var liveSourcesProvider: (() -> List<SourceBean>?)? = null

    @JvmStatic
    fun getSourcesForSearch(): HashMap<String, String>? {
        // The TV site sheet stores its multi-select in SearchSourcesState. Reading only the phone
        // KV selection meant the remote could tick a dozen 4K sites and still aggregate just the
        // home site, which is why the source row never grew past one chip.
        val tvPicked = com.github.avbox.osc.api.SearchSourcesState.state.value.pickedKeys
        if (tvPicked.isNotEmpty()) {
            return HashMap<String, String>().apply { tvPicked.forEach { this[it] = "1" } }
        }
        var checkSources: HashMap<String, String>? = null
        try {
            val api = KV.get(KVKeys.API_URL, "")
            if (api.isEmpty()) return null
            checkSources = SearchSettingsState.config.sourcesForSearch[api]
        } catch (e: Exception) {
            return null
        }
        if (checkSources == null || checkSources.isEmpty()) {
            checkSources = getSources()
        }
        return checkSources
    }

    @JvmStatic
    fun isSelectionStale(checked: HashMap<String, String>?): Boolean {
        val liveKeys = HashSet<String>()
        for (bean in liveSourcesProvider?.invoke().orEmpty()) {
            val key = bean.key ?: continue
            liveKeys.add(key)
        }
        return isSelectionStale(checked, liveKeys)
    }

    @JvmStatic
    fun isSelectionStale(checked: HashMap<String, String>?, liveSourceKeys: Set<String>): Boolean {
        if (checked == null || checked.isEmpty()) return false
        for (checkedKey in checked.keys) {
            if (!liveSourceKeys.contains(checkedKey)) return true
        }
        return false
    }

    @JvmStatic
    fun getSources(): HashMap<String, String> {
        val checkSources = HashMap<String, String>()
        for (bean in liveSourcesProvider?.invoke().orEmpty()) {
            if (!bean.isSearchable()) {
                continue
            }
            val key = bean.key ?: continue
            checkSources[key] = "1"
        }
        return checkSources
    }

}
