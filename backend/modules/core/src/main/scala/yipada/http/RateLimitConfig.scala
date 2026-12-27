package yipada.http

case class RateLimitConfig(
    enabled: Boolean = true,
    flagEvalMaxTokens: Int = 100,
    flagEvalRefillRate: Int = 100,
    adminMaxTokens: Int = 30,
    adminRefillRate: Int = 30,
)
