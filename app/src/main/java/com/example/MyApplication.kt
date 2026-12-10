package com.example

import android.app.Application
import android.util.Log
import com.example.automation.actions.OpenAppAction
import com.example.automation.tools.OpenAppTool
import com.example.automation.tools.ToolRegistry
import com.example.automation.verification.OpenAppVerifier
import com.example.automation.verification.VerificationRegistry
import android.app.Activity
import android.os.Bundle
import com.example.analytics.MaxActivityTracker
import kotlinx.coroutines.launch

class MyApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        Log.d("MyApplication", "Starting MAX application lifecycle...")

        val openAppAction = OpenAppAction()
        val openAppVerifier = OpenAppVerifier()
        val openAppTool = OpenAppTool(openAppAction)

        val flashlightTool = com.example.automation.tools.FlashlightTool()
        val whatsAppTool = com.example.features.whatsapp.WhatsAppTool()
        val whatsAppVerifier = com.example.features.whatsapp.WhatsAppVerifier()

        val scheduleTaskTool = com.example.automation.scheduler.ScheduleTaskTool()
        val cancelTaskTool = com.example.automation.scheduler.CancelTaskTool()
        val listScheduledTasksTool = com.example.automation.scheduler.ListScheduledTasksTool()

        val volumeAction = com.example.automation.actions.VolumeAction()
        val volumeTool = com.example.automation.tools.VolumeTool(volumeAction)
        val volumeVerifier = com.example.automation.verification.VolumeVerifier()

        val brightnessAction = com.example.automation.actions.BrightnessAction()
        val brightnessTool = com.example.automation.tools.BrightnessTool(brightnessAction)
        val brightnessVerifier = com.example.automation.verification.BrightnessVerifier()

        val ringerAction = com.example.automation.actions.RingerAction()
        val ringerTool = com.example.automation.tools.RingerTool(ringerAction)
        val ringerVerifier = com.example.automation.verification.RingerVerifier()

        val callPhoneAction = com.example.features.calls.actions.CallPhoneAction()
        val callTool = com.example.features.calls.CallTool(callPhoneAction)
        val callVerifier = com.example.features.calls.CallVerifier()

        val systemAction = com.example.automation.actions.SystemAction()
        val systemTool = com.example.automation.tools.SystemTool(systemAction)
        val systemVerifier = com.example.automation.verification.SystemVerifier()

        val youtubeTool = com.example.features.youtube.YoutubeTool()
        val youtubeVerifier = com.example.features.youtube.YoutubeVerifier()

        val wifiSettingsAction = com.example.automation.actions.WifiSettingsAction()
        val wifiTool = com.example.automation.tools.WifiTool(wifiSettingsAction)
        val wifiVerifier = com.example.automation.verification.WifiVerifier()

        val diagnosticsTool = com.example.automation.tools.DiagnosticsTool()
        val diagnosticsVerifier = com.example.automation.verification.DiagnosticsVerifier()

        val createContactAction = com.example.automation.actions.CreateContactAction()
        val createContactTool = com.example.automation.tools.CreateContactTool(createContactAction)
        val createContactVerifier = com.example.automation.verification.CreateContactVerifier()

        val windowsAgentTool = com.example.automation.tools.WindowsAgentTool()
        val locationTool = com.example.automation.tools.LocationTool()

        // New skills
        val shizukuTool = com.example.automation.tools.ShizukuTool()
        val shizukuVerifier = com.example.automation.verification.ShizukuVerifier()

        val bluetoothAction = com.example.automation.actions.BluetoothAction()
        val bluetoothTool = com.example.automation.tools.BluetoothTool(bluetoothAction)
        val bluetoothVerifier = com.example.automation.verification.BluetoothVerifier()

        val batteryAction = com.example.automation.actions.BatteryAction()
        val batteryTool = com.example.automation.tools.BatteryTool(batteryAction)
        val batteryVerifier = com.example.automation.verification.BatteryVerifier()

        val dndAction = com.example.automation.actions.DndAction()
        val dndTool = com.example.automation.tools.DndTool(dndAction)
        val dndVerifier = com.example.automation.verification.DndVerifier()

        val cameraAction = com.example.automation.actions.CameraAction()
        val cameraTool = com.example.automation.tools.CameraTool(cameraAction)
        val cameraVerifier = com.example.automation.verification.CameraVerifier()

        val calendarAction = com.example.automation.actions.CalendarAction()
        val calendarTool = com.example.automation.tools.CalendarTool(calendarAction)
        val calendarVerifier = com.example.automation.verification.CalendarVerifier()

        val notificationTool = com.example.automation.tools.NotificationTool()
        val mediaTool = com.example.automation.tools.MediaTool()
        val alarmTool = com.example.automation.tools.AlarmTool()
        val fileSearchTool = com.example.automation.tools.FileSearchTool()

        val settingsSearchTool = com.example.automation.tools.SettingsSearchTool()
        val deviceStatusTool = com.example.automation.tools.DeviceStatusTool(batteryAction)
        val usageStatsTool = com.example.automation.tools.UsageStatsTool()
        val clipboardTool = com.example.automation.tools.ClipboardTool()
        val routineTool = com.example.automation.tools.RoutineTool()
        val periodTrackerTool = com.example.automation.tools.PeriodTrackerTool()
        val periodTrackerVerifier = com.example.automation.verification.PeriodTrackerVerifier()

        val searchContactAction = com.example.automation.actions.SearchContactAction()
        val searchContactTool = com.example.automation.tools.SearchContactTool(searchContactAction)
        val searchContactVerifier = com.example.automation.verification.SearchContactVerifier()

        val answerCallAction = com.example.features.calls.actions.AnswerCallAction()
        val answerCallTool = com.example.features.calls.AnswerCallTool(answerCallAction)
        
        val rejectCallAction = com.example.features.calls.actions.RejectCallAction()
        val rejectCallTool = com.example.features.calls.RejectCallTool(rejectCallAction)
        
        val sendSmsAction = com.example.automation.actions.SendSmsAction()
        val smsTool = com.example.automation.tools.SmsTool(sendSmsAction)

        VerificationRegistry.register(openAppVerifier)
        VerificationRegistry.register(whatsAppVerifier)
        VerificationRegistry.register(volumeVerifier)
        VerificationRegistry.register(brightnessVerifier)
        VerificationRegistry.register(ringerVerifier)
        VerificationRegistry.register(callVerifier)
        VerificationRegistry.register(systemVerifier)
        VerificationRegistry.register(youtubeVerifier)
        VerificationRegistry.register(wifiVerifier)
        VerificationRegistry.register(diagnosticsVerifier)
        VerificationRegistry.register(createContactVerifier)
        VerificationRegistry.register(shizukuVerifier)
        VerificationRegistry.register(bluetoothVerifier)
        VerificationRegistry.register(batteryVerifier)
        VerificationRegistry.register(dndVerifier)
        VerificationRegistry.register(cameraVerifier)
        VerificationRegistry.register(calendarVerifier)
        VerificationRegistry.register(periodTrackerVerifier)
        VerificationRegistry.register(searchContactVerifier)
        VerificationRegistry.register(com.example.automation.verification.ClickUiVerifier())
        VerificationRegistry.register(com.example.automation.verification.PressEnterVerifier())
        VerificationRegistry.register(com.example.automation.verification.KeyboardActionVerifier())
        VerificationRegistry.register(com.example.automation.verification.WaitForUiVerifier())
        VerificationRegistry.register(com.example.automation.verification.AlarmVerifier())

        ToolRegistry.register(openAppTool)
        ToolRegistry.register(com.example.automation.tools.WaitForUiTool())
        ToolRegistry.register(com.example.automation.tools.WaitTool())
        ToolRegistry.register(flashlightTool)
        ToolRegistry.register(whatsAppTool)
        ToolRegistry.register(scheduleTaskTool)
        ToolRegistry.register(cancelTaskTool)
        ToolRegistry.register(listScheduledTasksTool)
        ToolRegistry.register(volumeTool)
        ToolRegistry.register(brightnessTool)
        ToolRegistry.register(ringerTool)
        ToolRegistry.register(callTool)
        ToolRegistry.register(systemTool)
        ToolRegistry.register(youtubeTool)
        ToolRegistry.register(wifiTool)
        ToolRegistry.register(diagnosticsTool)
        ToolRegistry.register(createContactTool)
        ToolRegistry.register(windowsAgentTool)
        ToolRegistry.register(locationTool)
        ToolRegistry.register(shizukuTool)
        ToolRegistry.register(bluetoothTool)
        ToolRegistry.register(batteryTool)
        ToolRegistry.register(dndTool)
        ToolRegistry.register(cameraTool)
        ToolRegistry.register(calendarTool)
        ToolRegistry.register(notificationTool)
        ToolRegistry.register(mediaTool)
        ToolRegistry.register(alarmTool)
        ToolRegistry.register(fileSearchTool)
        ToolRegistry.register(settingsSearchTool)
        ToolRegistry.register(deviceStatusTool)
        ToolRegistry.register(usageStatsTool)
        ToolRegistry.register(clipboardTool)
        ToolRegistry.register(routineTool)
        ToolRegistry.register(periodTrackerTool)
        ToolRegistry.register(searchContactTool)
        ToolRegistry.register(answerCallTool)
        ToolRegistry.register(rejectCallTool)
        ToolRegistry.register(smsTool)
        ToolRegistry.register(com.example.automation.tools.SaveMemoryTool())
        ToolRegistry.register(com.example.automation.tools.ForgetMemoryTool())
        ToolRegistry.register(com.example.smarthome.LgTvTool())
        ToolRegistry.register(com.example.automation.tools.ReminderTool())
        ToolRegistry.register(com.example.automation.tools.UnlockTool())
        ToolRegistry.register(com.example.automation.tools.ClickUiTool())
        ToolRegistry.register(com.example.automation.tools.TypeTextTool())
        ToolRegistry.register(com.example.automation.tools.PressEnterTool())
        ToolRegistry.register(com.example.automation.tools.ScrollTool())
        ToolRegistry.register(com.example.automation.tools.ScreenContextTool())
        ToolRegistry.register(com.example.automation.tools.UiAgentTool())
        ToolRegistry.register(com.example.automation.tools.ComputerUseTool())
        ToolRegistry.register(com.example.automation.tools.KeyboardActionTool())
        ToolRegistry.register(com.example.automation.tools.ClearTextTool())
        ToolRegistry.register(com.example.automation.tools.InspectScreenTool())
        ToolRegistry.register(com.example.automation.tools.SpotifySearchTool())
        ToolRegistry.register(com.example.automation.tools.InstagramBulkUnlikeTool())
        ToolRegistry.register(com.example.features.whatsapp.WhatsAppAutoReplyTool())
        ToolRegistry.register(com.example.features.whatsapp.WhatsAppGuestSummaryTool())

        VerificationRegistry.freeze()
        ToolRegistry.freeze()

        // Inject LLM Planning Provider into GoalPlanner
        val planningProvider = com.example.network.provider.GeminiPlanningProvider(this)
        com.example.automation.engine.GoalPlanner.setPlanningProvider(planningProvider)
        
        // Initialize central MaxRuntimeManager
        com.example.core.lifecycle.MaxRuntimeManager.initialize(this)

        // Initialize and start lifecycle-driven visual execution feedback overlay
        try {
            val visualFeedbackManager = com.example.ui.overlay.MaxVisualFeedbackManager(this)
            visualFeedbackManager.startListening(kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main))
        } catch (e: Exception) {
            Log.w("MyApplication", "Visual feedback overlay initialization deferred/failed: ${e.message}")
        }

        // Defer non-critical background services & scans to IO scope so Compose paints first frame immediately
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            // Background app scan
            try {
                com.example.knowledge.apps.InstalledAppsRepository.scanAndSaveInstalledApps(applicationContext)
            } catch (e: Exception) {
                Log.w("MyApplication", "Background apps scan deferred error", e)
            }

            // Restore runtime services safely if MAX is enabled
            com.example.core.lifecycle.MaxRuntimeManager.restoreRuntimeState(this@MyApplication)
        }

        // Foreground/Background Activity Tracker for Dynamic Capsule Overlay
        var startedActivities = 0
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: android.app.Activity, savedInstanceState: android.os.Bundle?) {}
            override fun onActivityStarted(activity: android.app.Activity) {
                startedActivities++
                _isMaxForeground.value = (startedActivities > 0)
            }
            override fun onActivityResumed(activity: android.app.Activity) {
                _isMaxForeground.value = true
            }
            override fun onActivityPaused(activity: android.app.Activity) {}
            override fun onActivityStopped(activity: android.app.Activity) {
                startedActivities = (startedActivities - 1).coerceAtLeast(0)
                _isMaxForeground.value = (startedActivities > 0)
            }
            override fun onActivitySaveInstanceState(activity: android.app.Activity, outState: android.os.Bundle) {}
            override fun onActivityDestroyed(activity: android.app.Activity) {}
        })

        // Initialize Firebase Licensing and Entitlement System
         val database = com.example.data.local.AppDatabase.getDatabase(this)
        maxLicenseManager = com.example.firebase.manager.MaxLicenseManager(this)
         com.example.memory.account.MemoryAccountScope.bind(maxLicenseManager.authManager)
         com.example.memory.sync.MemorySyncQueueCoordinator.configure(
             com.example.memory.sync.MemorySyncOperationQueue(
                 database.memorySyncOperationDao(),
                  com.example.memory.sync.FirestoreMemoryRemote(
                      com.example.firebase.firestore.FirestoreMemoryRepository(this, maxLicenseManager.authManager)
                  ),
                  conflictDao = database.memoryConflictDao()
             ),
             consent = { com.example.data.preferences.SettingsManager(this).isCloudMemorySyncEnabled }
         )
        maxLicenseManager.authManager.addSessionInvalidationListener(this) {
            com.example.memory.data.MemoryRepository.invalidateCachedContextIfInitialized()
            com.example.rag.engine.RagEngine.invalidateCachedContextIfInitialized()
            com.example.voice.assistant.AssistantLifecycleManager.getEngine()?.resetAccountContext()
        }
        maxLicenseManager.initialize()
        entitlementGate = com.example.firebase.manager.EntitlementGate(this, maxLicenseManager)

        licenseStorage = com.example.license.storage.LicenseStorage(database.licenseStateDao())
        licenseVerifier = com.example.license.licensing.LicenseVerifierImpl(com.example.license.LicenseConstants.MAX_PUBLIC_KEY)
        val trialManager = com.example.license.trial.TrialManagerImpl(licenseStorage)
        revocationProvider = com.example.license.revocation.GitHubRevocationProvider(licenseStorage, com.example.license.LicenseConstants.REVOCATION_URL)

        entitlementManager = com.example.license.entitlement.EntitlementManagerImpl(
            verifier = licenseVerifier,
            storage = licenseStorage,
            trialManager = trialManager,
            revocationProvider = revocationProvider,
            maxLicenseManagerProvider = { maxLicenseManager }
        )
        featureGate = com.example.license.entitlement.FeatureGate(entitlementManager)
        
        // Eagerly compute entitlement on startup and observe updates
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            entitlementManager.refresh()
            maxLicenseManager.currentLicense.collect {
                entitlementManager.refresh()
            }
        }

        Log.d("MyApplication", "MAX execution framework and Firebase licensing successfully initialized.")

        // Initialize centralized session tracking and lifecycle monitoring
        MaxActivityTracker.trackSessionStart(this)
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            private var startedActivities = 0

            override fun onActivityStarted(activity: Activity) {
                if (startedActivities == 0) {
                    _isMaxForeground.value = true
                    MaxActivityTracker.trackSessionStart(this@MyApplication)
                }
                startedActivities++
            }

            override fun onActivityStopped(activity: Activity) {
                startedActivities--
                if (startedActivities <= 0) {
                    startedActivities = 0
                    _isMaxForeground.value = false
                    MaxActivityTracker.trackSessionEnd(this@MyApplication)
                }
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivityResumed(activity: Activity) {
                MaxActivityTracker.trackSessionHeartbeat(this@MyApplication)
                MaxActivityTracker.trackScreenView(this@MyApplication, activity.javaClass.simpleName)
            }
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
    }

    lateinit var maxLicenseManager: com.example.firebase.manager.MaxLicenseManager
        private set
    lateinit var entitlementGate: com.example.firebase.manager.EntitlementGate
        private set
    lateinit var licenseStorage: com.example.license.storage.LicenseStorage
        private set
    lateinit var licenseVerifier: com.example.license.licensing.LicenseVerifier
        private set
    lateinit var revocationProvider: com.example.license.revocation.RevocationProvider
        private set
    lateinit var entitlementManager: com.example.license.entitlement.EntitlementManager
        private set
    lateinit var featureGate: com.example.license.entitlement.FeatureGate
        private set

    companion object {
        private val _isMaxForeground = kotlinx.coroutines.flow.MutableStateFlow(false)
        val isMaxForeground: kotlinx.coroutines.flow.StateFlow<Boolean> = _isMaxForeground

        fun setForegroundForTesting(foreground: Boolean) {
            _isMaxForeground.value = foreground
        }
    }
}
