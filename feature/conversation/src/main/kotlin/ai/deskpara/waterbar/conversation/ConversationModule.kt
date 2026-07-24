package ai.deskpara.waterbar.conversation

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import ai.deskpara.waterbar.conversation.audio.AndroidAudioRuntime
import ai.deskpara.waterbar.domain.ConversationState
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.Closeable
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch

@Singleton
class AndroidConversationRuntime @Inject constructor(
    @ApplicationContext context: Context,
) : ConversationRuntime, Closeable {
    private val job = SupervisorJob()
    private val scope = CoroutineScope(job + Dispatchers.Default)
    private val audio = AndroidAudioRuntime.createOrNull(context.assets, scope)
    private val delegate = ConversationOrchestrator(
        scope = scope,
        environment = OfflineStoryEnvironment(
            assetManager = context.assets,
            hotword = HotwordPort { audio?.detections ?: emptyFlow() },
        ).ports,
    )
    private val audioState = scope.launch {
        delegate.state.collect { state ->
            if (state is ConversationState.Idle && state.hotwordArmed && context.hasAudioPermission()) {
                audio?.armHotword()
            } else {
                audio?.disarmHotword()
            }
        }
    }

    override val state = delegate.state
    override val failure = delegate.failure
    override val trace = delegate.trace

    override fun start(configuration: RuntimeConfiguration, trigger: ai.deskpara.waterbar.domain.SessionTrigger) {
        delegate.start(configuration, trigger)
    }

    override fun setQuiet(enabled: Boolean) = delegate.setQuiet(enabled)

    override fun cancel() = delegate.cancel()

    override fun lifecycleStopped() {
        scope.launch { audio?.disarmHotword() }
        delegate.lifecycleStopped()
    }

    override fun audioPermissionChanged(granted: Boolean) {
        scope.launch {
            val idle = delegate.state.value as? ConversationState.Idle
            if (granted && idle?.hotwordArmed == true) audio?.armHotword() else audio?.disarmHotword()
        }
    }

    override fun close() {
        audioState.cancel()
        audio?.close()
        delegate.close()
        job.cancel()
    }
}

private fun Context.hasAudioPermission(): Boolean =
    checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

@Module
@InstallIn(SingletonComponent::class)
abstract class ConversationModule {
    @Binds
    @Singleton
    abstract fun bindConversationRuntime(runtime: AndroidConversationRuntime): ConversationRuntime
}
