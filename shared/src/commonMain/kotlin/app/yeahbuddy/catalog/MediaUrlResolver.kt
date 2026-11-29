// Turns a stored media path ("exercises/barbell-row/0.jpg") into a URL the image loader can fetch. The phone stores
// paths, not the server's URLs, so moving the media host (local API today, a CDN in M19) never strands cached rows.
package app.yeahbuddy.catalog

import app.yeahbuddy.config.BaseUrlProvider

class MediaUrlResolver(private val apiBaseUrl: BaseUrlProvider) {

    /**
     * Where media paths live, ending in "/". Until M19 that is the API's own `/media/` route (local and dev only);
     * M19 swaps in the CDN's `MEDIA_BASE_URL` per environment.
     */
    suspend fun mediaBaseUrl(): String = apiBaseUrl.baseUrl() + MEDIA_PREFIX

    /** [base] + [path]; the server's absolute [url] when there is no path (an older server); null when neither. */
    fun resolve(base: String, path: String?, url: String?): String? {
        val relative = path?.trim()?.trimStart('/')
        return when {
            !relative.isNullOrEmpty() -> base + relative
            !url.isNullOrBlank() -> url
            else -> null
        }
    }

    private companion object {
        const val MEDIA_PREFIX = "media/"
    }
}
