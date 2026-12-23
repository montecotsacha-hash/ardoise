package com.pronote.clay.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pronote.clay.AppContainer
import com.pronote.clay.core.Logger
import com.pronote.clay.core.PronoteResult
import com.pronote.clay.domain.TimetableLesson
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Explicit UI state of the timetable screen. */
sealed interface TimetableUiState {
    data object Loading : TimetableUiState

    data class Ready(
        /** Monday of the displayed week. */
        val weekStart: LocalDate,
        val lessons: List<TimetableLesson>,
    ) : TimetableUiState

    data class Error(val message: String) : TimetableUiState
}

/**
 * TimetableViewModel — loads one week of courses per selection.
 *
 * Swiping between days never refetches: the whole week arrives in one
 * repository call and is cached there. Only changing weeks hits the network.
 *
 * The narrow constructor takes the two things it actually needs, so the
 * ViewModel is unit-testable on the JVM without an Android container.
 */
class TimetableViewModel(
    private val loadTimetable: suspend (accountId: String, weekStartIso: String) -> PronoteResult<List<TimetableLesson>>,
    private val activeAccountId: () -> String?,
    // Redessine le widget « Aujourd'hui » : sa semaine vient de changer.
    private val onLessonsLoaded: () -> Unit = {},
) : ViewModel() {

    /** Production wiring: same behaviour through the app container. */
    constructor(container: AppContainer) : this(
        loadTimetable = { accountId, weekStartIso ->
            container.getTimetable.execute(accountId, weekStartIso)
        },
        activeAccountId = container::activeAccountId,
        onLessonsLoaded = container::refreshWidgets,
    )

    private val _state = MutableStateFlow<TimetableUiState>(TimetableUiState.Loading)
    val state: StateFlow<TimetableUiState> = _state.asStateFlow()

    private val _selectedDayIndex = MutableStateFlow(todayIndex())
    val selectedDayIndex: StateFlow<Int> = _selectedDayIndex.asStateFlow()

    private var weekStart: LocalDate = mondayOf(LocalDate.now())

    /** Chargement en cours : un changement de semaine rapide annule l'ancien. */
    private var loadJob: Job? = null

    init {
        loadWeek(weekStart)
    }

    /** Monday-first week containing today; the view shows 7 day slots. */
    fun weekDays(): List<LocalDate> = (0 until 7).map { weekStart.plusDays(it.toLong()) }

    fun weekLabel(): String {
        // Le bandeau montre les 7 jours (lundi -> dimanche) : le libellé
        // s'arrêtait au samedi, une case avant la fin de la semaine affichée.
        val end = weekStart.plusDays(6)
        val fmt = DateTimeFormatter.ofPattern("d MMM", Locale.FRENCH)
        return "Semaine du ${weekStart.format(fmt)} au ${end.format(fmt)}"
    }

    fun selectDay(index: Int) {
        _selectedDayIndex.value = index.coerceIn(0, 6)
    }

    fun shiftWeek(delta: Int) {
        val newStart = weekStart.plusWeeks(delta.toLong())
        // Changer de semaine garde le jour affiché. Forcer 0 en arrière et 6 en
        // avant renvoyait au dimanche (ou au lundi) selon le sens du geste,
        // alors que l'utilisateur suit un jour précis de sa semaine.
        _selectedDayIndex.value = _selectedDayIndex.value.coerceIn(0, 6)
        loadWeek(newStart)
    }

    /** Retries the week currently on screen, after a failed load. */
    fun reload() {
        loadWeek(weekStart)
    }

    private fun loadWeek(start: LocalDate) {
        weekStart = start
        _state.value = TimetableUiState.Loading
        val accountId = activeAccountId() ?: run {
            loadJob?.cancel()
            _state.value = TimetableUiState.Error("Aucun compte connecté.")
            return
        }

        // Une seule requête à la fois : la réponse d'une semaine abandonnée ne
        // doit jamais écraser la semaine affichée.
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            when (val result = loadTimetable(accountId, start.toString())) {
                is PronoteResult.Success -> {
                    if (start != weekStart) return@launch
                    _state.value = TimetableUiState.Ready(
                        weekStart = start,
                        lessons = result.value,
                    )
                    // Seule la semaine en cours alimente le widget du jour.
                    if (start == mondayOf(LocalDate.now())) onLessonsLoaded()
                }
                is PronoteResult.Failure -> {
                    if (start != weekStart) return@launch
                    Logger.warn("Timetable load failed")
                    _state.value = TimetableUiState.Error(
                        listOfNotNull(
                            result.error.userMessage.takeIf { it.isNotBlank() },
                            result.error.hint?.takeIf { it.isNotBlank() },
                        ).joinToString(" "),
                    )
                }
            }
        }
    }

    companion object {
        fun mondayOf(date: LocalDate): LocalDate =
            date.with(java.time.temporal.TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

        /** Index of today within its Monday-first week (0..6). */
        fun todayIndex(): Int = LocalDate.now().dayOfWeek.value - 1
    }
}
