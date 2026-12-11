package com.solutions5060.aria.ui.contacts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.solutions5060.aria.directory.CompanyResults
import com.solutions5060.aria.directory.CompanySearch
import com.solutions5060.aria.directory.DirectoryState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/** What the Company tab shows. [available] false: the PBX has no directory, and the tab is not offered. */
data class CompanyUiState(
    val available: Boolean = false,
    val query: String = "",
    val results: CompanyResults = CompanyResults(),
)

/** The Company tab of Contacts: the directory, searched as the user types. */
class CompanyViewModel(directory: StateFlow<DirectoryState>) : ViewModel() {

    private val query = MutableStateFlow("")

    val state: StateFlow<CompanyUiState> = combine(directory, query.asStateFlow()) { d, q ->
        CompanyUiState(available = d.available, query = q, results = CompanySearch.search(d.people, q))
    }.stateIn(viewModelScope, SharingStarted.Eagerly, CompanyUiState())

    fun search(text: String) {
        query.value = text
    }
}
