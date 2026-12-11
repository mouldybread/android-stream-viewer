package com.tpn.streamviewer.server

import fi.iki.elonen.NanoHTTPD.IHTTPSession

/** Moved from AndroidWebServer.extractPostData. */
internal fun extractPostData(session: IHTTPSession): String? {
    val files = HashMap<String, String>()
    session.parseBody(files)
    return files["postData"]
}
