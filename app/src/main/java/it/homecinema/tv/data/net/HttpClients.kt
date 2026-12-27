package it.homecinema.tv.data.net

import it.homecinema.tv.BuildConfig
import okhttp3.ConnectionSpec
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * The app's single HTTP client (TMDb, images, Plex, TheIntroDB, GitHub). No logging interceptor: URLs and the key must not end up in the logs.
 * TLS only: the manifest has to allow plain HTTP for home servers, so an `http://` request is refused here instead.
 */
object HttpClients {
    val okHttp: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectionSpecs(listOf(ConnectionSpec.MODERN_TLS))
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                chain.proceed(
                    chain.request().newBuilder()
                        .header("User-Agent", "Kinora/${BuildConfig.VERSION_NAME} (Android TV)")
                        .build(),
                )
            }
            .build()
    }
}
