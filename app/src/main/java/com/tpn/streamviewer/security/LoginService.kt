package com.tpn.streamviewer.security

sealed class LoginResult {
    class Success(val token: String) : LoginResult()
    object Invalid : LoginResult()
    class Locked(val retryAfterSeconds: Int) : LoginResult()
}

/** The code check behind POST /api/login. Locked addresses are refused even with the right code. */
class LoginService(
    private val access: AccessControl,
    private val limiter: RateLimiter
) {
    fun login(peerAddress: String, code: String?): LoginResult {
        val wait = limiter.retryAfterSeconds(peerAddress)
        if (wait > 0) {
            return LoginResult.Locked(wait)
        }
        if (access.checkCode(code)) {
            limiter.recordSuccess(peerAddress)
            return LoginResult.Success(access.createSession())
        }
        limiter.recordFailure(peerAddress)
        return LoginResult.Invalid
    }
}
