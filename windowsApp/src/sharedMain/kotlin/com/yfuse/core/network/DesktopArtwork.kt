package com.yfuse.core.network

/** Local lookup only. Shared cards never get a server password, bearer token or remote image URI. */
internal object EmbyImages {
    fun primary(baseUrl: String, itemId: String, tag: String?, maxHeight: Int, accessToken: String?): String? {
        require(accessToken.isNullOrEmpty() && tag == null && maxHeight > 0)
        if (itemId.isBlank() || baseUrl.isBlank()) return null
        return "$baseUrl:$itemId"
    }
}
