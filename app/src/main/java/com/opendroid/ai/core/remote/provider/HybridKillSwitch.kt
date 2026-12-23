package com.opendroid.ai.core.remote.provider

import com.opendroid.ai.core.connector.KillSwitch
import com.opendroid.ai.core.remote.RemoteSessionManager
import com.opendroid.ai.core.remote.ReconnectionCoordinator
import java.util.UUID

/**
 * One redaction-safe audit event for the hybrid orchestrator.
 *
 * Carries exactly: event id, timestamp, device id, action, approval state, result, and
 * provider. It never carries screen text, typed text, credentials, or argument payloads.
 */
data class HybridAuditEvent(
    val eventId: String,
    val timestampMs: Long,
    val deviceId: String?,
    val action: String,
    val approvalState: String,
    val result: String,
    val providerId: RemoteProviderId?,
)

/** Bounded in-memory audit sink. Events are redacted on entry as a final safety net. */
class HybridAuditLog(
    private val maxEvents: Int = 200,
    private val clock: () -> Long = System::currentTimeMillis,
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
) {
    private val events = ArrayDeque<HybridAuditEvent>()

    @Synchronized
    fun record(
        deviceId: String?,
        action: String,
        approvalState: String,
        result: String,
        providerId: RemoteProviderId?,
    ): HybridAuditEvent {
        val event = HybridAuditEvent(
            eventId = idGenerator(),
            timestampMs = clock(),
            deviceId = deviceId?.let { CredentialRedactor.redact(it) },
            action = CredentialRedactor.redact(action),
            approvalState = approvalState,
            result = CredentialRedactor.redact(result),
            providerId = providerId,
        )
        events.addLast(event)
        while (events.size > maxEvents) events.removeFirst()
        return event
    }

    @Synchronized
    fun recent(limit: Int = 50): List<HybridAuditEvent> =
        events.toList().takeLast(limit.coerceIn(1, maxEvents))

    @Synchronized
    fun size(): Int = events.size
}

/**
 * The hybrid-orchestrator Kill Switch.
 *
 * Engaging it (Phase 2 contract):
 *  1. ends every active remote session ([RemoteSessionManager.onKillSwitch]);
 *  2. halts reconnect backoff by marking every desired target undesired, so no supervisor
 *     retries after the switch ([ReconnectionCoordinator.wantDisconnected] for each target);
 *  3. clears ephemeral in-memory credentials ([EphemeralCredentialVault.clearAll]);
 *  4. blocks pending input — the [inputBlocked] flag is consulted by the input path, and the
 *     desktop-input authorization is dropped by the UI/ViewModel on engage;
 *  5. disables the process-wide automation gate ([KillSwitch.disable]);
 *  6. writes a redaction-safe audit event.
 *
 * Persisted pairings and provider configs are deliberately NOT deleted: the kill switch stops
 * activity, it does not forget the owner's devices. Re-enabling automation is the existing
 * explicit owner action.
 */
class HybridKillSwitchCoordinator(
    private val sessions: RemoteSessionManager,
    private val reconnection: ReconnectionCoordinator,
    private val ephemeralCredentials: EphemeralCredentialVault,
    private val auditLog: HybridAuditLog,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    @Volatile
    private var blocked = true // fail-closed until the owner enables automation

    /** True while input must be blocked (kill switch engaged or automation never enabled). */
    val inputBlocked: Boolean get() = blocked

    fun engage(reason: String = "owner engaged the kill switch"): HybridAuditEvent {
        val ended = sessions.onKillSwitch()
        for (target in reconnection.all()) {
            if (target.desired) reconnection.wantDisconnected(target.targetId)
        }
        ephemeralCredentials.clearAll()
        blocked = true
        KillSwitch.disable()
        return auditLog.record(
            deviceId = null,
            action = "kill_switch_engage",
            approvalState = "owner",
            result = CredentialRedactor.redact(
                "$reason; ended ${ended.size} session(s); ephemeral credentials cleared; input blocked"
            ),
            providerId = null,
        )
    }

    /** Record a session end that happened outside the kill switch (audit completeness). */
    fun recordSessionEnd(deviceId: String, reason: String, providerId: RemoteProviderId?) {
        auditLog.record(
            deviceId = deviceId,
            action = "session_end",
            approvalState = "system",
            result = CredentialRedactor.redact(reason),
            providerId = providerId,
        )
    }

    /** Owner re-enable path: unblocks input. Automation itself still needs KillSwitch.enable(). */
    fun disengage(): HybridAuditEvent {
        blocked = false
        return auditLog.record(
            deviceId = null,
            action = "kill_switch_disengage",
            approvalState = "owner",
            result = "input unblocked by owner; automation gate unchanged",
            providerId = null,
        )
    }

    fun isEngaged(): Boolean = blocked && !KillSwitch.isEnabled
}
