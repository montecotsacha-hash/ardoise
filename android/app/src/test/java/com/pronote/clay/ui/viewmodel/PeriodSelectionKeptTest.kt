package com.pronote.clay.ui.viewmodel

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pronote.clay.AppContainer
import com.pronote.clay.data.local.LocalDataSource
import com.pronote.clay.domain.PeriodOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Le trimestre choisi appartient à l'utilisateur, pas à la synchro.
 *
 * Il n'était écrit qu'au retour d'une collecte réussie : un changement de
 * trimestre hors ligne — ou sur une session morte — revenait à l'ancien
 * trimestre au lancement suivant, sans que rien ne le dise.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class PeriodSelectionKeptTest {

    private val account = "acct-periodes"
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        AppContainer.debugConnector = null
    }

    @Test
    fun `le trimestre choisi survit à un échec de chargement`() = runTest(dispatcher) {
        val context = RuntimeEnvironment.getApplication()
        val store = LocalDataSource(context)
        store.savePeriods(
            account,
            listOf(PeriodOption("T1", "1er trimestre"), PeriodOption("T2", "2e trimestre")),
        )
        store.saveSelectedPeriod(account, "T1")

        val container = AppContainer(context)
        container.setActiveAccount(account)
        val viewModel = HomeViewModel(container, updateChecker = null, ioDispatcher = dispatcher)
        dispatcher.scheduler.advanceUntilIdle()

        viewModel.selectPeriod("T2")
        dispatcher.scheduler.advanceUntilIdle()

        // Aucun identifiant en coffre : la collecte ne peut qu'échouer, et
        // c'est précisément le cas qui perdait le choix.
        assertEquals("T2", container.getSelectedPeriod.execute(account))
        assertEquals("T2", LocalDataSource(context).loadSelectedPeriod(account))
        val state = viewModel.state.value
        assertTrue(
            "état après échec : $state",
            state is HomeUiState.Error || state is HomeUiState.SyncIssue,
        )
    }
}
