package yipada.admin.http.server

import cats.effect.Async
import cats.syntax.all.*
import cats.~>
import org.typelevel.doobie.ConnectionIO
import sttp.tapir.server.ServerEndpoint
import yipada.admin.auth.*
import yipada.admin.db.{DeviceCodeRepo, UserRepo}
import yipada.admin.http.endpoints.*
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse

import java.security.SecureRandom
import java.time.Instant
import java.time.temporal.ChronoUnit

class DeviceAuthServerEndpoints[F[_]: Async](
    deviceCodeRepo: DeviceCodeRepo[ConnectionIO],
    userRepo: UserRepo[ConnectionIO],
    sessionService: SessionTokenService[F],
    refreshTokenService: RefreshTokenService[F],
    transact: ConnectionIO ~> F,
    baseUrl: String,
) {

  private val random                  = new SecureRandom()
  private val DeviceCodeExpiryMinutes = 15
  private val PollIntervalSeconds     = 5
  private val TokenExpirySeconds      = 3600

  /** Generate a secure random device code (64 chars hex). */
  private def generateDeviceCode(): String = {
    val bytes = new Array[Byte](32)
    random.nextBytes(bytes)
    bytes.map("%02x".format(_)).mkString
  }

  /** Generate a user-friendly code (XXXX-XXXX format). */
  private def generateUserCode(): String = {
    val chars = "BCDFGHJKLMNPQRSTVWXYZ23456789" // Excludes ambiguous chars
    val code  = (1 to 8).map(_ => chars(random.nextInt(chars.length))).mkString
    s"${code.take(4)}-${code.drop(4)}"
  }

  private def validateSession(token: String): F[Either[ErrorResponse, AuthenticatedUser]] =
    sessionService.validateToken(token).flatMap {
      case Left(SessionError.ExpiredToken) =>
        Async[F].pure(Left(ErrorResponse("Token expired")))
      case Left(SessionError.InvalidatedToken) =>
        Async[F].pure(Left(ErrorResponse("Session expired, please log in again")))
      case Left(SessionError.InvalidToken(_)) =>
        Async[F].pure(Left(ErrorResponse("Invalid token")))
      case Left(SessionError.MalformedPayload(_)) =>
        Async[F].pure(Left(ErrorResponse("Malformed token")))
      case Right(payload) =>
        transact(userRepo.getById(payload.userId)).map {
          case None       => Left(ErrorResponse("User not found"))
          case Some(user) =>
            Right(
              AuthenticatedUser(
                id = user.id,
                externalId = user.data.externalId,
                email = user.data.details.email.value,
                firstName = user.data.details.firstName,
                lastName = user.data.details.lastName,
                authMethod = user.data.authMethod,
              )
            )
        }
    }

  val deviceAuth: ServerEndpoint[Any, F] =
    DeviceAuthEndpoints.deviceAuth.serverLogic { _ =>
      val deviceCode = generateDeviceCode()
      val userCode   = generateUserCode()
      val expiresAt  = Instant.now().plus(DeviceCodeExpiryMinutes, ChronoUnit.MINUTES)

      transact(deviceCodeRepo.create(deviceCode, userCode, expiresAt)).map { case (dc, uc) =>
        Right(
          DeviceAuthResponse(
            deviceCode = dc,
            userCode = uc,
            verificationUri = s"$baseUrl/device",
            verificationUriComplete = s"$baseUrl/device?code=$uc",
            expiresIn = DeviceCodeExpiryMinutes * 60,
            interval = PollIntervalSeconds,
          )
        )
      }
    }

  val deviceToken: ServerEndpoint[Any, F] =
    DeviceAuthEndpoints.deviceToken.serverLogic { request =>
      for {
        _       <- transact(deviceCodeRepo.markPolled(request.deviceCode))
        codeOpt <- transact(deviceCodeRepo.findByDeviceCode(request.deviceCode))
        result  <- codeOpt match {
          case None =>
            // Code not found or expired
            Async[F].pure(Left(DeviceTokenError.ExpiredToken))

          case Some(code) if code.authorizedAt.isEmpty =>
            // Not yet authorized
            Async[F].pure(Left(DeviceTokenError.AuthorizationPending))

          case Some(code) =>
            // Authorized - generate tokens
            code.userId match {
              case None =>
                Async[F].pure(Left(DeviceTokenError.AccessDenied))
              case Some(userId) =>
                transact(userRepo.getById(userId)).flatMap {
                  case None =>
                    Async[F].pure(Left(DeviceTokenError.AccessDenied))
                  case Some(user) =>
                    val authUser = AuthenticatedUser(
                      id = user.id,
                      externalId = user.data.externalId,
                      email = user.data.details.email.value,
                      firstName = user.data.details.firstName,
                      lastName = user.data.details.lastName,
                      authMethod = user.data.authMethod,
                    )
                    // Each code gives tokens only once, also when two requests arrive at the same time
                    transact(deviceCodeRepo.consume(request.deviceCode)).flatMap {
                      case false => Async[F].pure(Left(DeviceTokenError.ExpiredToken))
                      case true  =>
                        for {
                          accessToken   <- sessionService.createToken(authUser)
                          refreshCookie <- refreshTokenService.createToken(user.id)
                        } yield Right(
                          DeviceTokenSuccess(
                            accessToken = accessToken.accessToken,
                            tokenType = "Bearer",
                            expiresIn = TokenExpirySeconds,
                            refreshToken = Some(refreshCookie.content),
                          )
                        )
                    }
                }
            }
        }
      } yield result
    }

  val deviceAuthorize: ServerEndpoint[Any, F] =
    DeviceAuthEndpoints.deviceAuthorize
      .serverSecurityLogic(validateSession)
      .serverLogic { user => request =>
        val normalizedCode = request.userCode.toUpperCase.replace(" ", "").replace("-", "")
        val formattedCode  = s"${normalizedCode.take(4)}-${normalizedCode.drop(4)}"

        transact(deviceCodeRepo.authorize(formattedCode, user.id)).map {
          case true =>
            Right(DeviceAuthorizeResponse(success = true, message = "Device authorized successfully"))
          case false =>
            Left(ErrorResponse("Invalid or expired user code"))
        }
      }

  val deviceVerify: ServerEndpoint[Any, F] =
    DeviceAuthEndpoints.deviceVerify.serverLogic { userCode =>
      val normalizedCode = userCode.toUpperCase.replace(" ", "").replace("-", "")
      val formattedCode  = s"${normalizedCode.take(4)}-${normalizedCode.drop(4)}"

      transact(deviceCodeRepo.findByUserCode(formattedCode)).map {
        case Some(_) =>
          Right(DeviceAuthorizeResponse(success = true, message = "Code is valid"))
        case None =>
          Left(ErrorResponse("Invalid or expired user code"))
      }
    }

  val all: List[ServerEndpoint[Any, F]] =
    List(
      deviceAuth,
      deviceToken,
      deviceAuthorize,
      deviceVerify,
    )
}
