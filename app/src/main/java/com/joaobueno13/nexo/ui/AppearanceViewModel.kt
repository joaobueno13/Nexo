package com.joaobueno13.nexo.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.joaobueno13.nexo.data.AppearanceRepository
import com.joaobueno13.nexo.domain.Appearance
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class AppearanceViewModel(private val repository: AppearanceRepository) : ViewModel() {
    private val _state = MutableStateFlow<Appearance?>(null)

    /** Null até a primeira leitura do que ficou salvo. */
    val state: StateFlow<Appearance?> = _state.asStateFlow()

    init {
        viewModelScope.launch { _state.value = repository.load() }
    }

    fun change(appearance: Appearance) {
        _state.value = appearance
        viewModelScope.launch { repository.save(appearance) }
    }
}
