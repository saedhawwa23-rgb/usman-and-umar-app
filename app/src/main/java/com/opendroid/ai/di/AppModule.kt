package com.opendroid.ai.di

import android.content.Context
import android.os.Build
import com.opendroid.ai.core.drive.GoogleDriveUploader
import com.opendroid.ai.core.drive.NotebookDriveUploader
import com.opendroid.ai.core.security.AndroidProviderCredentialStore
import com.opendroid.ai.data.repository.NotebookLibraryStore
import com.opendroid.ai.data.repository.NotebookRepository
import com.opendroid.ai.core.security.AndroidSensitiveMemoryStore
import com.opendroid.ai.core.security.AndroidUserProfileStore
import com.opendroid.ai.core.security.ProviderCredentialStore
import com.opendroid.ai.core.security.SensitiveMemoryStore
import com.opendroid.ai.core.security.UserProfileStore
import com.opendroid.ai.core.settings.AndroidAppSettingsStore
import com.opendroid.ai.core.settings.AppSettingsStore
import com.opendroid.ai.accessibility.AndroidCallFlowVerifier
import com.opendroid.ai.accessibility.CallFlowVerifier
import com.opendroid.ai.actions.AndroidMediaPlaybackVerifier
import com.opendroid.ai.actions.ActionDispatcher
import com.opendroid.ai.actions.MediaPlaybackVerifier
import com.opendroid.ai.core.agent.ActionSequenceExecutor
import com.opendroid.ai.accessibility.AndroidAgentToolEnvironment
import com.opendroid.ai.core.agent.AgentToolEnvironment
import com.opendroid.ai.core.remote.DeviceKeyStore
import com.opendroid.ai.core.remote.KeystorePairedDesktopStore
import com.opendroid.ai.core.remote.PairedDesktopStore
import com.opendroid.ai.core.remote.RemoteDesktopClient
import com.opendroid.ai.core.remote.LanRemoteClient
import com.opendroid.ai.core.remote.LanRemoteControlServer
import com.opendroid.ai.core.remote.RemoteApprovalGate
import com.opendroid.ai.core.remote.RemoteTransportController
import com.opendroid.ai.core.remote.PersistentDeviceKeyStore
import com.opendroid.ai.core.remote.RemoteControlCoordinator
import com.opendroid.ai.core.remote.RemoteControlService
import com.opendroid.ai.core.remote.RemoteSessionManager
import com.opendroid.ai.core.remote.EncryptedReconnectStateStore
import com.opendroid.ai.core.remote.ReconnectStateStore
import com.opendroid.ai.core.remote.ReconnectionCoordinator
import com.opendroid.ai.core.remote.RemoteReconnectSupervisor
import com.opendroid.ai.core.remote.provider.AndroidVpnSlotObserver
import com.opendroid.ai.core.remote.provider.DeviceWallCoordinator
import com.opendroid.ai.core.remote.provider.EphemeralCredentialVault
import com.opendroid.ai.core.remote.provider.ExistingDesktopAgentProvider
import com.opendroid.ai.core.remote.provider.GatewayCoordinator
import com.opendroid.ai.core.remote.provider.HeadscaleGatewayProvider
import com.opendroid.ai.core.remote.provider.HybridAuditLog
import com.opendroid.ai.core.remote.provider.HybridKillSwitchCoordinator
import com.opendroid.ai.core.remote.provider.ProviderConfigStore
import com.opendroid.ai.core.remote.provider.QuickDeskProvider
import com.opendroid.ai.core.remote.provider.RemoteAccessProviderRegistry
import com.opendroid.ai.core.remote.provider.RemoteDesktopMcpConnector
import com.opendroid.ai.core.remote.provider.RustDeskProvider
import com.opendroid.ai.core.remote.provider.SecureProviderConfigStore
import com.opendroid.ai.core.plugin.EncryptedPluginGrantStore
import com.opendroid.ai.core.plugin.PersistentAuthorizationStore
import com.opendroid.ai.core.plugin.PluginExecutionGate
import com.opendroid.ai.core.plugin.PluginInstaller
import com.opendroid.ai.core.plugin.PluginRegistry
import com.opendroid.ai.core.connector.McpToolDiscovery
import com.opendroid.ai.core.connector.UniversalToolRegistry
import com.opendroid.ai.core.oauth.OAuthTokenVault
import com.opendroid.ai.core.security.KeystoreSecretBytesStore
import com.opendroid.ai.core.security.SecretBytesStore
import com.usmanandumar.workspace.core.workflow.ExecutionReceiptStore
import com.usmanandumar.workspace.core.workflow.FileExecutionReceiptStore
import com.usmanandumar.workspace.core.workflow.FileWorkflowRunStore
import com.usmanandumar.workspace.core.workflow.WorkflowRunStore
import com.opendroid.ai.core.security.KeystoreSecretRecords
import com.opendroid.ai.core.security.SharedPreferencesSecretRecordStorage
import com.opendroid.ai.core.security.AndroidKeyStoreAeadCipher
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    fun provideContext(@ApplicationContext context: Context): Context {
        return context
    }

    @Provides
    @Singleton
    fun provideNotebookLibraryStore(repository: NotebookRepository): NotebookLibraryStore = repository

    @Provides
    @Singleton
    fun provideNotebookDriveUploader(uploader: GoogleDriveUploader): NotebookDriveUploader = uploader

    @Provides
    @Singleton
    fun provideProviderCredentialStore(@ApplicationContext context: Context): ProviderCredentialStore {
        return AndroidProviderCredentialStore(context)
    }

    @Provides
    @Singleton
    fun provideUserProfileStore(@ApplicationContext context: Context): UserProfileStore {
        return AndroidUserProfileStore(context)
    }

    @Provides
    @Singleton
    fun provideSensitiveMemoryStore(@ApplicationContext context: Context): SensitiveMemoryStore {
        return AndroidSensitiveMemoryStore(context)
    }

    @Provides
    @Singleton
    fun provideAppSettingsStore(@ApplicationContext context: Context): AppSettingsStore {
        return AndroidAppSettingsStore(context)
    }

    @Provides
    @Singleton
    fun provideSocialCredentialStore(@ApplicationContext context: Context): com.opendroid.ai.core.security.SocialCredentialStore {
        return com.opendroid.ai.core.security.AndroidSocialCredentialStore(context)
    }

    @Provides
    @Singleton
    fun provideCallFlowVerifier(): CallFlowVerifier = AndroidCallFlowVerifier()

    @Provides
    @Singleton
    fun provideMediaPlaybackVerifier(): MediaPlaybackVerifier = AndroidMediaPlaybackVerifier()

    /**
     * Encrypted, Keystore-backed storage for paired-device keys, kept in the same SharedPreferences
     * file the other secret stores use. A value that cannot be decrypted is treated as absent, so a
     * lost key fails closed (the device reads as unpaired) instead of falling back to plaintext.
     */
    @Provides
    @Singleton
    fun provideRemoteDeviceKeyStore(@ApplicationContext context: Context): DeviceKeyStore =
        PersistentDeviceKeyStore(
            KeystoreSecretBytesStore(
                KeystoreSecretRecords(
                    storage = SharedPreferencesSecretRecordStorage(
                        context.applicationContext.getSharedPreferences(REMOTE_PREFERENCES, Context.MODE_PRIVATE)
                    ),
                    cipher = AndroidKeyStoreAeadCipher(REMOTE_KEY_ALIAS),
                )
            )
        )

    @Provides
    @Singleton
    fun provideRemoteControlService(keyStore: DeviceKeyStore): RemoteControlService =
        RemoteControlService(keyStore = keyStore)

    /** Legacy encrypted peer records, kept separate from LAN control keys and RDP credentials. */
    @Provides
    @Singleton
    fun providePairedDesktopStore(@ApplicationContext context: Context): PairedDesktopStore =
        KeystorePairedDesktopStore(
            KeystoreSecretBytesStore(
                KeystoreSecretRecords(
                    storage = SharedPreferencesSecretRecordStorage(
                        context.applicationContext.getSharedPreferences(DESKTOP_PREFERENCES, Context.MODE_PRIVATE)
                    ),
                    cipher = AndroidKeyStoreAeadCipher(DESKTOP_KEY_ALIAS),
                )
            )
        )

    @Provides
    @Singleton
    fun provideRemoteDesktopClient(
        store: PairedDesktopStore,
        @ApplicationContext context: Context,
    ): RemoteDesktopClient = RemoteDesktopClient(
        store = store,
        deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
    )

    @Provides
    @Singleton
    fun provideRemoteSessionManager(): RemoteSessionManager = RemoteSessionManager()

    /**
     * Keystore-backed storage for authorization and reconnect records. A separate alias and
     * preferences file from the pairing stores, so the three features cannot overwrite each other's
     * records. No plaintext fallback: a value that cannot be decrypted reads as absent.
     */
    @Provides
    @Singleton
    fun provideAuthorizationSecretStore(@ApplicationContext context: Context): SecretBytesStore =
        KeystoreSecretBytesStore(
            KeystoreSecretRecords(
                storage = SharedPreferencesSecretRecordStorage(
                    context.applicationContext.getSharedPreferences(AUTH_PREFERENCES, Context.MODE_PRIVATE)
                ),
                cipher = AndroidKeyStoreAeadCipher(AUTH_KEY_ALIAS),
            )
        )

    @Provides
    @Singleton
    fun provideReconnectStateStore(secrets: SecretBytesStore): ReconnectStateStore =
        EncryptedReconnectStateStore(secrets)

    @Provides
    @Singleton
    fun provideReconnectionCoordinator(store: ReconnectStateStore): ReconnectionCoordinator =
        ReconnectionCoordinator(store)

    @Provides
    @Singleton
    fun provideRemoteReconnectSupervisor(
        coordinator: ReconnectionCoordinator,
        store: PairedDesktopStore,
        client: RemoteDesktopClient,
    ): RemoteReconnectSupervisor = RemoteReconnectSupervisor(
        coordinator = coordinator,
        paired = store,
        connect = { desktop ->
            client.connect(
                host = desktop.host,
                port = desktop.port,
                pairingCode = null,
                onState = { },
                onScreenFrame = { },
                onMessage = { },
            ).isSuccess
        },
    )

    @Provides
    @Singleton
    fun providePluginRegistry(): PluginRegistry = PluginRegistry()

    /**
     * The one tool registry the agent loop uses. Providing it here means the Plugin platform and the
     * agent share a single registry: a plugin that is approved in the Plugin screen is visible to
     * the agent, and a revoked plugin's tools stop resolving immediately.
     *
     * The hybrid-orchestrator remote-desktop/gateway connector is registered here as a built-in.
     * Its mutating tools carry SENSITIVE/HIGH risk, so the registry's Human Approval gate must
     * ALLOW (and the Kill Switch must be enabled) before any of them can execute; the connector
     * re-checks the approval marker itself as defense in depth.
     */
    @Provides
    @Singleton
    fun provideUniversalToolRegistry(
        registry: RemoteAccessProviderRegistry,
        gateway: GatewayCoordinator,
        configStore: ProviderConfigStore,
        auditLog: HybridAuditLog,
        hybridKillSwitch: HybridKillSwitchCoordinator,
    ): UniversalToolRegistry = UniversalToolRegistry().apply {
        register(
            RemoteDesktopMcpConnector(
                registry = registry,
                gateway = gateway,
                configStore = configStore,
                auditLog = auditLog,
                inputBlocked = { hybridKillSwitch.inputBlocked },
                onGatewayConnect = { com.opendroid.ai.core.remote.provider.ProviderResult.Success(Unit) },
                onGatewayDisconnect = {
                    gateway.disconnectLocalState()
                    com.opendroid.ai.core.remote.provider.ProviderResult.Success(Unit)
                },
            )
        )
    }

    @Provides
    @Singleton
    fun provideMcpToolDiscovery(): McpToolDiscovery = McpToolDiscovery()

    @Provides
    @Singleton
    fun provideOAuthTokenVault(secrets: SecretBytesStore): OAuthTokenVault = OAuthTokenVault(secrets)

    @Provides
    @Singleton
    fun providePluginInstaller(
        pluginRegistry: PluginRegistry,
        toolRegistry: UniversalToolRegistry,
    ): PluginInstaller = PluginInstaller(
        pluginRegistry = pluginRegistry,
        toolRegistry = toolRegistry,
        appVersion = com.opendroid.ai.BuildConfig.VERSION_NAME,
    )

    @Provides
    @Singleton
    fun providePersistentAuthorizationStore(
        secrets: SecretBytesStore,
        pluginRegistry: PluginRegistry,
    ): PersistentAuthorizationStore = PersistentAuthorizationStore(
        grants = EncryptedPluginGrantStore(secrets),
        pluginRegistry = pluginRegistry,
    )

    @Provides
    @Singleton
    fun providePluginPlatformService(
        pluginRegistry: PluginRegistry,
        installer: PluginInstaller,
        toolRegistry: UniversalToolRegistry,
        authorizationStore: PersistentAuthorizationStore,
        mcpDiscovery: McpToolDiscovery,
    ): com.opendroid.ai.core.plugin.PluginPlatformService =
        com.opendroid.ai.core.plugin.PluginPlatformService(
            registry = pluginRegistry,
            installer = installer,
            toolRegistry = toolRegistry,
            authorizationStore = authorizationStore,
            mcpDiscovery = mcpDiscovery,
            appVersion = com.opendroid.ai.BuildConfig.VERSION_NAME,
        )

    @Provides
    @Singleton
    fun providePluginExecutionGate(
        pluginRegistry: PluginRegistry,
        authorizationStore: PersistentAuthorizationStore,
    ): PluginExecutionGate = PluginExecutionGate(pluginRegistry, authorizationStore)

    /**
     * Durable workflow state, so an interrupted multi-plugin workflow resumes after an application
     * or process restart. The receipt store is separate: it records that an external effect has
     * already been requested, so a resume never repeats it.
     */
    @Provides
    @Singleton
    fun provideWorkflowRunStore(@ApplicationContext context: Context): WorkflowRunStore =
        FileWorkflowRunStore(File(context.filesDir, "workflows/runs.json"))

    @Provides
    @Singleton
    fun provideExecutionReceiptStore(@ApplicationContext context: Context): ExecutionReceiptStore =
        FileExecutionReceiptStore(File(context.filesDir, "workflows/receipts.json"))

    @Provides
    @Singleton
    fun provideRemoteControlCoordinator(
        service: RemoteControlService,
        sessions: RemoteSessionManager,
    ): RemoteControlCoordinator = RemoteControlCoordinator(service = service, sessions = sessions)

    @Provides
    @Singleton
    fun provideRemoteApprovalGate(): RemoteApprovalGate = RemoteApprovalGate()

    @Provides
    @Singleton
    fun provideLanRemoteControlServer(
        service: RemoteControlService,
        approvalGate: RemoteApprovalGate,
        environment: AgentToolEnvironment,
    ): LanRemoteControlServer = LanRemoteControlServer(
        service = service,
        approvalGate = approvalGate,
        environment = environment,
    )

    @Provides
    @Singleton
    fun provideRemoteTransportController(server: LanRemoteControlServer): RemoteTransportController =
        RemoteTransportController(server)

    @Provides
    @Singleton
    fun provideLanRemoteClient(): LanRemoteClient = LanRemoteClient()

    @Provides
    @Singleton
    fun provideInternetSharingController(): com.opendroid.ai.core.remote.InternetSharingController =
        com.opendroid.ai.core.remote.InternetSharingController()

    @Provides
    @Singleton
    fun provideInternetGatewayController(
        @ApplicationContext context: Context,
    ): com.opendroid.ai.core.remote.gateway.InternetGatewayController =
        com.opendroid.ai.core.remote.gateway.InternetGatewayController(context.applicationContext)

    @Provides
    @Singleton
    fun provideTailscaleDetector(
        @ApplicationContext context: Context,
    ): com.opendroid.ai.core.remote.TailscaleDetector =
        com.opendroid.ai.core.remote.TailscaleDetector(context.applicationContext)

    @Provides
    @Singleton
    fun provideExitIpVerifier(): com.opendroid.ai.core.remote.gateway.ExitIpVerifier =
        com.opendroid.ai.core.remote.gateway.ExitIpVerifier()

    /**
     * Gateway credentials get their own preferences file and Keystore alias so the WireGuard
     * private key cannot be confused with, or overwritten by, the pairing and authorization records.
     */
    @Provides
    @Singleton
    fun provideGatewayKeyStore(@ApplicationContext context: Context): com.opendroid.ai.core.remote.gateway.GatewayKeyStore =
        com.opendroid.ai.core.remote.gateway.GatewayKeyStore(
            KeystoreSecretBytesStore(
                KeystoreSecretRecords(
                    storage = SharedPreferencesSecretRecordStorage(
                        context.applicationContext.getSharedPreferences(GATEWAY_PREFERENCES, Context.MODE_PRIVATE)
                    ),
                    cipher = AndroidKeyStoreAeadCipher(GATEWAY_KEY_ALIAS),
                )
            )
        )

    @Provides
    @Singleton
    fun provideAgentToolEnvironment(environment: AndroidAgentToolEnvironment): AgentToolEnvironment =
        environment

    // ---- Hybrid task orchestrator (Phases 1-3) ----

    /**
     * Provider configuration (RustDesk servers, Headscale gateway intent) in its own
     * preferences file and Keystore alias, so provider secrets cannot be confused with the
     * pairing, authorization, or gateway records. Backed by the same Keystore AEAD store as
     * every other secret in this app; no plaintext fallback.
     */
    @Provides
    @Singleton
    fun provideProviderConfigStore(@ApplicationContext context: Context): ProviderConfigStore =
        SecureProviderConfigStore(
            KeystoreSecretBytesStore(
                KeystoreSecretRecords(
                    storage = SharedPreferencesSecretRecordStorage(
                        context.applicationContext.getSharedPreferences(PROVIDER_PREFERENCES, Context.MODE_PRIVATE)
                    ),
                    cipher = AndroidKeyStoreAeadCipher(PROVIDER_KEY_ALIAS),
                )
            )
        )

    @Provides
    @Singleton
    fun provideEphemeralCredentialVault(): EphemeralCredentialVault = EphemeralCredentialVault()

    @Provides
    @Singleton
    fun provideHybridAuditLog(): HybridAuditLog = HybridAuditLog()

    /**
     * The four-provider registry. The desktop-agent provider wraps the live
     * [RemoteDesktopClient]; its connected-device probe is wired by the ViewModel, which
     * owns the session state, via [ExistingDesktopAgentProvider]'s lambdas being bound to
     * the store here and the connected id defaulting to null until the ViewModel observes
     * a connection (the wall then reports AVAILABLE, never a fabricated CONNECTED).
     */
    @Provides
    @Singleton
    fun provideRemoteAccessProviderRegistry(
        configStore: ProviderConfigStore,
        desktopStore: PairedDesktopStore,
        desktopClient: RemoteDesktopClient,
    ): RemoteAccessProviderRegistry = RemoteAccessProviderRegistry(
        listOf(
            ExistingDesktopAgentProvider(
                client = desktopClient,
                pairedDesktops = { desktopStore.load() },
                connectedDeviceId = { null },
            ),
            RustDeskProvider(configStore),
            QuickDeskProvider(),
            HeadscaleGatewayProvider(configStore),
        )
    )

    @Provides
    @Singleton
    fun provideDeviceWallCoordinator(
        registry: RemoteAccessProviderRegistry,
        hybridKillSwitch: HybridKillSwitchCoordinator,
    ): DeviceWallCoordinator = DeviceWallCoordinator(
        registry = registry,
        // Production must reflect the real hybrid Kill Switch state: while the switch is
        // engaged (or automation was never enabled, fail-closed), wall open/reconnect
        // actions are refused. Previously this was hardcoded { false }.
        killSwitchActive = { hybridKillSwitch.inputBlocked },
    )

    @Provides
    @Singleton
    fun provideGatewayCoordinator(
        configStore: ProviderConfigStore,
        tailscaleDetector: com.opendroid.ai.core.remote.TailscaleDetector,
    ): GatewayCoordinator = GatewayCoordinator(
        configStore = configStore,
        vpnSlotObserver = AndroidVpnSlotObserver(tailscaleDetector),
    )

    @Provides
    @Singleton
    fun provideHybridKillSwitchCoordinator(
        sessions: RemoteSessionManager,
        reconnection: ReconnectionCoordinator,
        vault: EphemeralCredentialVault,
        auditLog: HybridAuditLog,
    ): HybridKillSwitchCoordinator = HybridKillSwitchCoordinator(
        sessions = sessions,
        reconnection = reconnection,
        ephemeralCredentials = vault,
        auditLog = auditLog,
    )

    @Provides
    @Singleton
    fun provideOkHttpClient(): OkHttpClient {
        return OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    @Provides
    @Singleton
    fun provideActionSequenceExecutor(
        actionDispatcher: dagger.Lazy<ActionDispatcher>
    ): ActionSequenceExecutor = ActionSequenceExecutor(
        executeAction = { action, params, context ->
            actionDispatcher.get().execute(action, params, context)
        },
        hasAction = { action -> actionDispatcher.get().hasAction(action) }
    )

    private const val REMOTE_PREFERENCES = "remote_control_secure"
    private const val REMOTE_KEY_ALIAS = "opendroid_remote_control_key"
    private const val DESKTOP_PREFERENCES = "remote_desktop_secure"
    private const val DESKTOP_KEY_ALIAS = "opendroid_remote_desktop_key"
    private const val AUTH_PREFERENCES = "authorization_secure"
    private const val AUTH_KEY_ALIAS = "opendroid_authorization_key"
    private const val GATEWAY_PREFERENCES = "gateway_secure"
    private const val GATEWAY_KEY_ALIAS = "opendroid_gateway_key"
    private const val PROVIDER_PREFERENCES = "remote_providers_secure"
    private const val PROVIDER_KEY_ALIAS = "opendroid_remote_providers_key"
}
