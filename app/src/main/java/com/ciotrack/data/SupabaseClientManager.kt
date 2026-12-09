package com.ciotrack.data

import android.content.Context
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.storage.Storage

object SupabaseClientManager {
    private const val SUPABASE_URL = "https://femfvubxipfnbcbzwkzw.supabase.co"
    private const val SUPABASE_KEY = "sb_publishable_8aA-3JiaRoptIDNHkWzErA_itiBYkF_"

    private var _client: SupabaseClient? = null

    fun getClient(): SupabaseClient {
        if (_client == null) {
            _client = createSupabaseClient(
                supabaseUrl = SUPABASE_URL,
                supabaseKey = SUPABASE_KEY
            ) {
                install(Auth)
                install(Postgrest)
                install(Storage)
            }
        }
        return _client!!
    }
}