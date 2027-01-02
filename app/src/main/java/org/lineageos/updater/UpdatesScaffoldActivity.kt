/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.updater

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.android.settingslib.spa.framework.compose.LocalNavController
import com.android.settingslib.spa.framework.compose.NavControllerWrapper
import com.android.settingslib.spa.framework.theme.SettingsTheme
import org.lineageos.updater.controller.UpdaterController
import org.lineageos.updater.data.ChangelogState
import org.lineageos.updater.data.Update
import org.lineageos.updater.data.UpdateStatus
import org.lineageos.updater.preferences.PreferencesActivity
import org.lineageos.updater.ui.SystemUpdateScreen
import org.lineageos.updater.ui.tv.TvUpdatesScreen
import org.lineageos.updater.ui.tv.isTelevision
import org.lineageos.updater.updates.action.AlertDialogState
import org.lineageos.updater.updates.action.UpdateAction
import org.lineageos.updater.updates.action.UpdateActionDialog
import org.lineageos.updater.updates.action.UpdateActionHandler
import org.lineageos.updater.updates.state.ProgressState
import org.lineageos.updater.updates.state.UpdateItemState
import org.lineageos.updater.updates.state.UpdateItemStateMapper
import org.lineageos.updater.updates.state.UpdateOperationPhase
import org.lineageos.updater.updatescheck.UpdatesCheckModel
import org.lineageos.updater.updatescheck.UpdatesCheckState
import org.lineageos.updater.updatescheck.UpdatesCheckUiState
import org.lineageos.updater.updatescheck.rememberUpdatesCheckUiState

abstract class UpdatesScaffoldActivity : ComponentActivity() {
    private val viewModel by viewModels<UpdatesViewModel>()
    private var activeUpdaterController: UpdaterController? by mutableStateOf(null)
    private var controllerStateVersion: Int by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
    }

    protected fun setupCompose() {
        setContent {
            val navController = remember {
                object : NavControllerWrapper {
                    override fun navigate(route: String, popUpCurrent: Boolean) {}
                    override fun navigateBack() = finish()
                }
            }

            CompositionLocalProvider(LocalNavController provides navController) {
                SettingsTheme {
                    val uiState by viewModel.uiState.collectAsState()
                    UpdatesScaffoldContent(
                        uiState = uiState,
                        updaterController = activeUpdaterController,
                        controllerStateVersion = controllerStateVersion,
                        onBackClick = { finish() },
                        onRefreshClick = { onRefreshClick() },
                        onLocalUpdateClick = { onLocalUpdateClick() },
                        onPreferencesClick = {
                            startActivity(
                                Intent(
                                    this@UpdatesScaffoldActivity,
                                    PreferencesActivity::class.java,
                                )
                            )
                        },
                        onControllerStateChanged = { notifyControllerStateChanged() },
                    )
                }
            }
        }
    }

    protected fun setUpdaterController(controller: UpdaterController?) {
        activeUpdaterController = controller
        notifyControllerStateChanged()
    }

    protected fun notifyControllerStateChanged() {
        controllerStateVersion++
    }

    open fun onRefreshClick() {}
    open fun onLocalUpdateClick() {}
    open fun exportUpdate(update: Update) {}
}

@Composable
private fun UpdatesScaffoldContent(
    uiState: UpdatesViewModel.UiState,
    updaterController: UpdaterController?,
    controllerStateVersion: Int,
    onBackClick: () -> Unit,
    onRefreshClick: () -> Unit,
    onLocalUpdateClick: () -> Unit,
    onPreferencesClick: () -> Unit,
    onControllerStateChanged: () -> Unit,
) {
    val actionDialogState = remember { mutableStateOf<AlertDialogState?>(null) }
    val actionState = rememberUpdatesActionState(
        model = uiState.updatesCheckModel,
        updates = uiState.updates,
        updaterController = updaterController,
        controllerStateVersion = controllerStateVersion,
        showDialog = { actionDialogState.value = it },
        onControllerStateChanged = onControllerStateChanged,
    )

    if (isTelevision()) {
        TvUpdatesScreen(
            title = getTitleForUpdateStatus(uiState.updates),
            checkModel = uiState.updatesCheckModel,
            checkUiState = actionState.checkUiState,
            items = actionState.items,
            dialog = actionDialogState.value,
            onDismissDialog = { actionDialogState.value = null },
            onAction = actionState.onAction,
            onRefreshClick = onRefreshClick,
            onLocalUpdateClick = onLocalUpdateClick,
            onPreferencesClick = onPreferencesClick,
        )
        return
    }

    actionDialogState.value?.let { dialog ->
        UpdateActionDialog(
            dialog = dialog,
            onDismiss = { actionDialogState.value = null },
        )
    }

    val model = uiState.updatesCheckModel
    val checkState = actionState.checkUiState.displayedState
    val item = getDisplayedItem(actionState.items)
    val isOngoing = item?.progress != null || item?.phase == UpdateOperationPhase.WAITING_FOR_REBOOT
    val isChecking = updaterController == null ||
            checkState == UpdatesCheckState.Checking && !isOngoing
    val allowNewUpdates = updaterController?.isBusy != true
    val errorRes = getErrorRes(item, checkState)
    val isLocalUpdate = item?.downloadId == Update.LOCAL_ID

    SystemUpdateScreen(
        headline = stringResource(getHeadlineRes(item, checkState, isChecking)),
        supportingText = (errorRes ?: getNoteRes(item))?.let {
            stringResource(it, stringResource(R.string.brand_name))
        },
        supportingTextIsError = errorRes != null,
        isBusy = isChecking,
        canCheckForUpdates = model.canCheckForUpdates && allowNewUpdates,
        allowNewUpdates = allowNewUpdates,
        showDeviceInfo = item == null,
        lastCheckedTimestamp = if (item == null) model.lastCheckedTimestamp else 0L,
        onBackClick = onBackClick,
        onCheckClick = onRefreshClick,
        onLocalUpdateClick = onLocalUpdateClick,
        onPreferencesClick = onPreferencesClick,
        updateItem = item.takeUnless { isChecking },
        changelogState = if (isLocalUpdate) ChangelogState.Idle else uiState.changelogState,
        onUpdateAction = { action ->
            item?.let { actionState.onAction(action, it.downloadId) }
        },
    )
}

private fun getDisplayedItem(items: List<UpdateItemState>): UpdateItemState? =
    items.firstOrNull { it.phase == UpdateOperationPhase.WAITING_FOR_REBOOT }
        ?: items.firstOrNull {
            val progress = it.progress
            progress != null && !(progress is ProgressState.Determinate && progress.isPaused)
        }
        ?: items.firstOrNull { it.downloadId == Update.LOCAL_ID }
        ?: items.firstOrNull()

@StringRes
private fun getHeadlineRes(
    item: UpdateItemState?,
    checkState: UpdatesCheckState,
    isChecking: Boolean,
): Int = when {
    isChecking -> R.string.checking_for_update_title

    item != null -> when (item.phase) {
        UpdateOperationPhase.IDLE -> R.string.update_available_title
        UpdateOperationPhase.DOWNLOADING -> R.string.downloading_update_title
        UpdateOperationPhase.DOWNLOAD_PAUSED,
        UpdateOperationPhase.DOWNLOAD_ERROR,
        UpdateOperationPhase.INSTALLATION_SUSPENDED -> R.string.update_paused_title
        UpdateOperationPhase.VERIFYING -> R.string.verifying_update_title
        UpdateOperationPhase.VERIFICATION_FAILED -> R.string.verification_failed_title
        UpdateOperationPhase.VERIFIED -> R.string.update_ready_to_install_title
        UpdateOperationPhase.INSTALLING_RECOVERY,
        UpdateOperationPhase.INSTALLING,
        UpdateOperationPhase.FINALIZING -> R.string.installing_update_title
        UpdateOperationPhase.INSTALLATION_FAILED -> R.string.install_failed_title
        UpdateOperationPhase.WAITING_FOR_REBOOT -> R.string.restart_to_complete_title
    }

    checkState == UpdatesCheckState.NoInternet || checkState == UpdatesCheckState.Error ->
        R.string.updates_check_failed_title

    else -> R.string.system_up_to_date_title
}

@StringRes
private fun getErrorRes(item: UpdateItemState?, checkState: UpdatesCheckState): Int? = when {
    item?.phase == UpdateOperationPhase.DOWNLOAD_ERROR -> R.string.snack_download_failed
    item?.phase == UpdateOperationPhase.VERIFICATION_FAILED ->
        R.string.snack_download_verification_failed
    checkState == UpdatesCheckState.Error -> R.string.updates_check_failed
    checkState == UpdatesCheckState.NoInternet && item == null ->
        R.string.check_your_internet_connection
    else -> null
}

@StringRes
private fun getNoteRes(item: UpdateItemState?): Int? =
    item?.installNote?.takeIf { it != R.string.list_full_install }

/** The update list's items and how to act on them, shared by the phone and TV layouts. */
private class UpdatesActionState(
    val items: List<UpdateItemState>,
    val checkUiState: UpdatesCheckUiState,
    val onAction: (UpdateAction, String) -> Unit,
)

@Composable
private fun rememberUpdatesActionState(
    model: UpdatesCheckModel,
    updates: List<Update>,
    updaterController: UpdaterController?,
    controllerStateVersion: Int,
    showDialog: (AlertDialogState) -> Unit,
    onControllerStateChanged: () -> Unit,
): UpdatesActionState {
    val context = androidx.compose.ui.platform.LocalContext.current
    val activity = context as UpdatesScaffoldActivity
    val networkMonitor =
        remember { (context.applicationContext as UpdaterApplication).networkMonitor }
    val networkState by networkMonitor.networkState.collectAsState(
        initial = networkMonitor.currentNetworkState,
    )
    val userPreferencesRepository =
        remember { (context.applicationContext as UpdaterApplication).userPreferencesRepository }
    val streamUpdatesEnabled by userPreferencesRepository.streamUpdatesFlow.collectAsState(
        initial = true,
    )

    val updateItems = remember(
        updates,
        updaterController,
        networkState,
        streamUpdatesEnabled,
        controllerStateVersion,
    ) {
        val controller = updaterController ?: return@remember emptyList()
        val mapper = UpdateItemStateMapper(context, controller, streamUpdatesEnabled)
        updates.mapNotNull { update ->
            controller.getUpdate(update.downloadId)?.let {
                mapper.map(it, networkState)
            }
        }
    }

    val actionHandler = remember(updaterController) {
        updaterController?.let { controller ->
            UpdateActionHandler(
                activity = activity,
                updaterController = controller,
                exportUpdate = { update -> activity.exportUpdate(update) },
                showDialog = showDialog,
            )
        }
    }
    val updatesCheckUiState = rememberUpdatesCheckUiState(model.state)

    return UpdatesActionState(
        items = updateItems,
        checkUiState = updatesCheckUiState,
        onAction = { action, downloadId ->
            val controller = updaterController
            val update = controller?.getUpdate(downloadId)
            if (update != null) {
                actionHandler?.perform(action, update)
                onControllerStateChanged()
            }
        },
    )
}

@Composable
private fun getTitleForUpdateStatus(updates: List<Update>): String = when {
    updates.any { it.status == UpdateStatus.UPDATED_NEED_REBOOT } ->
        stringResource(R.string.installing_update_finished)

    updates.any { it.status == UpdateStatus.INSTALLATION_FAILED } ->
        stringResource(R.string.installing_update_error)

    updates.any {
        it.status == UpdateStatus.INSTALLING ||
                it.status == UpdateStatus.INSTALLATION_SUSPENDED
    } -> stringResource(R.string.installing_update)

    else -> stringResource(R.string.display_name)
}
