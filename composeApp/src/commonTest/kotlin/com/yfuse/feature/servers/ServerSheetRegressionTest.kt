package com.yfuse.feature.servers

import com.arkivanov.mvikotlin.main.store.DefaultStoreFactory
import com.yfuse.core.model.MediaServerKind
import com.yfuse.feature.testRegistry
import com.yfuse.feature.testRepo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ServerSheetRegressionTest {
    @Test
    fun proxy_path_round_trips_and_only_a_real_provider_change_clears_the_password() =
        runTest {
            Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
            try {
                val store =
                    ServersStoreFactory(
                        DefaultStoreFactory(),
                        testRepo { error("Typing must not authenticate") },
                        testRegistry(),
                    ).create()
                try {
                    store.accept(ServersIntent.OpenAddDialog)
                    store.accept(ServersIntent.HostChanged("https://media.example.com:8443/video/"))
                    store.accept(ServersIntent.UsernameChanged("demo"))
                    store.accept(ServersIntent.PasswordChanged("draft"))
                    store.accept(ServersIntent.ProviderChanged(MediaServerKind.Emby))
                    assertEquals("draft", store.state.form.password)
                    assertEquals("/video", store.state.form.basePath)
                    store.accept(ServersIntent.BasePathChanged("cinema/"))
                    assertEquals("https://media.example.com:8443/cinema", store.state.form.url)
                    store.accept(ServersIntent.BasePathChanged(""))
                    assertEquals("https://media.example.com:8443", store.state.form.url)
                    store.accept(ServersIntent.ProtocolChanged(false))
                    assertEquals("http://media.example.com:8443", store.state.form.url)
                    assertTrue(store.state.form.canSubmit)
                    store.accept(ServersIntent.ProviderChanged(MediaServerKind.Jellyfin))
                    assertEquals("", store.state.form.password)
                } finally {
                    store.dispose()
                }
            } finally {
                Dispatchers.resetMain()
            }
        }
}
