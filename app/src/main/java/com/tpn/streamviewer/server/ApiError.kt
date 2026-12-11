package com.tpn.streamviewer.server

import fi.iki.elonen.NanoHTTPD.Response

/** A failure that the router turns into an HTTP status and a {success:false,message} body. */
internal open class ApiError(val status: Response.IStatus, message: String) : Exception(message)

internal class BadRequest(message: String) : ApiError(Response.Status.BAD_REQUEST, message)

internal class NotFound(message: String) : ApiError(Response.Status.NOT_FOUND, message)

/** The body is longer than [MAX_BODY_BYTES]. The request guard refuses most of these first. */
internal class BodyTooLarge : ApiError(Responses.statusFor(413), "Request body too large")
