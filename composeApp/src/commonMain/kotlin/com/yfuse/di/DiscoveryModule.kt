package com.yfuse.di

import com.russhwolf.settings.Settings
import com.yfuse.core.data.SearchHistory
import com.yfuse.core.data.TmdbHomeCache
import com.yfuse.core.data.TmdbRepository
import com.yfuse.feature.search.SearchRequests
import org.koin.core.module.Module
import org.koin.core.qualifier.named
import org.koin.dsl.module
import org.koin.dsl.onClose

/**
 * Finding something to watch beyond what the servers list: TMDB, whose last home recommendations
 * are kept in [feedCacheSettings], and search, with its history and the searches other pages ask for.
 */
internal fun discoveryModule(feedCacheSettings: () -> Settings): Module =
    module {
        single(
            org.koin.core.qualifier
                .named("public-ratings-http"),
        ) {
            io.ktor.client.HttpClient(
                com.yfuse.core.network
                    .tmdbHttpEngine(),
            ) {
                expectSuccess = true
                install(io.ktor.client.plugins.HttpTimeout) {
                    requestTimeoutMillis = 6_000
                    connectTimeoutMillis = 3_000
                    socketTimeoutMillis = 6_000
                }
            }
        } onClose { it?.close() }
        single {
            com.yfuse.core.data
                .PlatformRatingsRepository(get(named("public-ratings-http")), get())
        }
        single { TmdbRepository(get(named("tmdb-http"))) }
        single { TmdbHomeCache(lazy(feedCacheSettings)) }
        single { SearchHistory(get(), get()) }
        single { SearchRequests() }
    }
