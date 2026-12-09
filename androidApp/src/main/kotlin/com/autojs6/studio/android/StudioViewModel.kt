package com.autojs6.studio.android

import com.autojs6.studio.ui.*

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.autojs6.studio.model.AndroidProjectStorage
import com.autojs6.studio.ui.StudioState
import io.ktor.client.engine.okhttp.OkHttp

/**
 * Holds the studio state across Activity re-creation.
 *
 * Before this, `StudioState` lived in `remember { }`: rotating the phone, switching dark mode or
 * changing the font size threw away the undo stack, the remembered tokens, a running simulation
 * and the recorder's execution id (so the phone-side script could no longer be stopped).
 */
class StudioViewModel(app: Application) : AndroidViewModel(app) {

    val state: StudioState = StudioState(
        platform = AndroidPlatform(app),
        storage = AndroidProjectStorage(app),
        engineFactory = OkHttp
    ).also {
        it.init()
        // 与 StudioState 的真实生命周期绑定：Activity 转屏/后台销毁时悬浮条服务仍能拿到状态。
        StudioRuntime.state = it
    }

    override fun onCleared() {
        if (StudioRuntime.state === state) StudioRuntime.state = null
        // Releases the coroutine scope and the OkHttp pool; otherwise the old state keeps
        // holding sockets after the last screen is gone.
        state.dispose()
        super.onCleared()
    }
}
