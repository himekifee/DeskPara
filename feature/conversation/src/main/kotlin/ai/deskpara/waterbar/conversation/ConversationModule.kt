package ai.deskpara.waterbar.conversation

import android.content.Context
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

@Singleton
class AndroidConversationRuntime @Inject constructor(
    @ApplicationContext context: Context,
) : ConversationRuntime, Closeable {
    private val job = SupervisorJob()
    private val delegate = ConversationOrchestrator(
        scope = CoroutineScope(job + Dispatchers.Default),
        environment = OfflineStoryEnvironment(context.assets).ports,
    )

    override val state = delegate.state
    override val failure = delegate.failure
    override val trace = delegate.trace

    override fun start(configuration: RuntimeConfiguration, trigger: ai.deskpara.waterbar.domain.SessionTrigger) {
        delegate.start(configuration, trigger)
    }

    override fun setQuiet(enabled: Boolean) = delegate.setQuiet(enabled)

    override fun cancel() = delegate.cancel()

    override fun lifecycleStopped() = delegate.lifecycleStopped()

    override fun close() {
        delegate.close()
        job.cancel()
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class ConversationModule {
    @Binds
    @Singleton
    abstract fun bindConversationRuntime(runtime: AndroidConversationRuntime): ConversationRuntime
}
