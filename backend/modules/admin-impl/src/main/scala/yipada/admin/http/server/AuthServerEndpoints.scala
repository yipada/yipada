package yipada.admin.http.server

import cats.effect.Async
import cats.syntax.all.*
import cats.~>
import org.http4s.ResponseCookie
import org.typelevel.doobie.ConnectionIO
import sttp.model.headers.{Cookie, CookieValueWithMeta}
import sttp.tapir.server.ServerEndpoint
import yipada.admin.auth.*
import yipada.admin.db.{AuditLogRepo, SessionInvalidationRepo, SystemAdminRepo, UserPreferencesRepo, UserRepo}
import yipada.admin.http.endpoints.*
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse
import yipada.admin.model.{AuditAction, AuthMethod, EntityType, Theme, UserDetails}
import yipada.core.model.Email

import java.time.Instant

class AuthServerEndpoints[F[_]: Async](
    userRepo: UserRepo[ConnectionIO],
    userPreferencesRepo: UserPreferencesRepo[ConnectionIO],
    systemAdminRepo: SystemAdminRepo[ConnectionIO],
    auditLogRepo: AuditLogRepo[ConnectionIO],
    passwordAuth: PasswordAuth[F],
    sessionService: SessionTokenService[F],
    refreshTokenService: RefreshTokenService[F],
    sessionInvalidationRepo: SessionInvalidationRepo[ConnectionIO],
    permissionService: PermissionService[F],
    unifiedAuth: UnifiedAuth[F],
    transact: ConnectionIO ~> F,
    userDeletionService: UserDeletionService[F],
) {

  /** Convert http4s ResponseCookie to sttp CookieValueWithMeta. */
  private def toCookieValueWithMeta(cookie: ResponseCookie): CookieValueWithMeta =
    CookieValueWithMeta.unsafeApply(
      value = cookie.content,
      expires = None,
      maxAge = cookie.maxAge,
      domain = cookie.domain,
      path = cookie.path,
      secure = cookie.secure,
      httpOnly = cookie.httpOnly,
      sameSite = cookie.sameSite.map {
        case org.http4s.SameSite.Strict => Cookie.SameSite.Strict
        case org.http4s.SameSite.Lax    => Cookie.SameSite.Lax
        case org.http4s.SameSite.None   => Cookie.SameSite.None
      },
      otherDirectives = Map.empty,
    )

  val login: ServerEndpoint[Any, F] =
    AuthEndpoints.login.serverLogic { request =>
      for {
        userOpt <- transact(userRepo.findByEmail(request.email))
        result  <- userOpt match {
          case None =>
            Async[F].pure(Left(ErrorResponse("Invalid email or password")))
          case Some(user) if user.data.authMethod != AuthMethod.Password =>
            Async[F].pure(Left(ErrorResponse("This account uses external authentication")))
          case Some(user) =>
            transact(userRepo.getPasswordHash(user.id)).flatMap {
              case None =>
                Async[F].pure(Left(ErrorResponse("Invalid email or password")))
              case Some(hash) =>
                passwordAuth.checkPassword(request.password, hash).flatMap {
                  case true =>
                    val authUser = AuthenticatedUser(
                      id = user.id,
                      externalId = user.data.externalId,
                      email = user.data.details.email.value,
                      firstName = user.data.details.firstName,
                      lastName = user.data.details.lastName,
                      authMethod = user.data.authMethod,
                    )
                    for {
                      _             <- transact(userRepo.updateLastActive(user.id))
                      accessToken   <- sessionService.createToken(authUser)
                      refreshCookie <- refreshTokenService.createToken(user.id)
                    } yield Right((accessToken, toCookieValueWithMeta(refreshCookie)))
                  case false =>
                    Async[F].pure(Left(ErrorResponse("Invalid email or password")))
                }
            }
        }
      } yield result
    }

  /** Delegate session validation to UnifiedAuth for single source of truth */
  private def validateSession(token: String): F[Either[ErrorResponse, AuthenticatedUser]] =
    unifiedAuth.validateSessionToken(token)

  val refresh: ServerEndpoint[Any, F] = AuthEndpoints.refresh.serverLogic {
    case None =>
      Async[F].pure(Left(ErrorResponse("No refresh token provided")))
    case Some(refreshToken) =>
      refreshTokenService.validateAndRotate(refreshToken).flatMap {
        case Left(RefreshTokenError.InvalidToken) =>
          Async[F].pure(Left(ErrorResponse("Invalid refresh token")))
        case Left(RefreshTokenError.ExpiredToken) =>
          Async[F].pure(Left(ErrorResponse("Refresh token expired")))
        case Left(RefreshTokenError.RevokedToken) =>
          Async[F].pure(Left(ErrorResponse("Refresh token revoked")))
        case Left(RefreshTokenError.ReuseDetected) =>
          Async[F].pure(Left(ErrorResponse("Refresh token reuse detected, please log in again")))
        case Right((userId, newRefreshCookie)) =>
          transact(userRepo.getById(userId)).flatMap {
            case None =>
              Async[F].pure(Left(ErrorResponse("User not found")))
            case Some(user) =>
              val authUser = AuthenticatedUser(
                id = user.id,
                externalId = user.data.externalId,
                email = user.data.details.email.value,
                firstName = user.data.details.firstName,
                lastName = user.data.details.lastName,
                authMethod = user.data.authMethod,
              )
              for {
                _           <- transact(userRepo.updateLastActive(user.id))
                accessToken <- sessionService.createToken(authUser)
              } yield Right((accessToken, toCookieValueWithMeta(newRefreshCookie)))
          }
      }
  }

  val logout: ServerEndpoint[Any, F] =
    AuthEndpoints.logout
      .serverSecurityLogic(validateSession)
      .serverLogic { user => _ =>
        for {
          _   <- refreshTokenService.revokeAllForUser(user.id)
          now <- Async[F].delay(Instant.now())
          _   <- transact(sessionInvalidationRepo.invalidateAllForUser(user.id, now))
        } yield Right(toCookieValueWithMeta(refreshTokenService.clearCookie))
      }

  val logoutEverywhere: ServerEndpoint[Any, F] =
    AuthEndpoints.logoutEverywhere
      .serverSecurityLogic(validateSession)
      .serverLogic { user => _ =>
        for {
          _   <- refreshTokenService.revokeAllForUser(user.id)
          now <- Async[F].delay(Instant.now())
          _   <- transact(sessionInvalidationRepo.invalidateAllForUser(user.id, now))
        } yield Right(toCookieValueWithMeta(refreshTokenService.clearCookie))
      }

  val me: ServerEndpoint[Any, F] =
    AuthEndpoints.me
      .serverSecurityLogic(validateSession)
      .serverLogic { user => _ =>
        transact(
          for {
            verified      <- userRepo.isEmailVerified(user.id)
            isSystemAdmin <- systemAdminRepo.isSystemAdmin(user.id)
          } yield Right(
            UserInfoResponse(
              id = user.id,
              email = user.email,
              firstName = user.firstName,
              lastName = user.lastName,
              authMethod = user.authMethod.toString.toLowerCase,
              emailVerified = verified,
              isSystemAdmin = isSystemAdmin,
            )
          )
        )
      }

  val updateMe: ServerEndpoint[Any, F] =
    AuthEndpoints.updateMe
      .serverSecurityLogic(validateSession)
      .serverLogic { user => request =>
        val details = UserDetails(
          email = Email.fromStringUnsafe(user.email), // Keep existing (already-normalized) email
          firstName = request.firstName,
          lastName = request.lastName,
        )
        transact(userRepo.updateDetails(user.id, details).flatMap {
          case Left(err) => Left(ErrorResponse(err)).pure[ConnectionIO]
          case Right(_)  =>
            for {
              userOpt       <- userRepo.getById(user.id)
              verified      <- userRepo.isEmailVerified(user.id)
              isSystemAdmin <- systemAdminRepo.isSystemAdmin(user.id)
            } yield userOpt match {
              case None              => Left(ErrorResponse("User not found"))
              case Some(updatedUser) =>
                Right(
                  UserInfoResponse(
                    id = updatedUser.id,
                    email = updatedUser.data.details.email.value,
                    firstName = updatedUser.data.details.firstName,
                    lastName = updatedUser.data.details.lastName,
                    authMethod = updatedUser.data.authMethod.toString.toLowerCase,
                    emailVerified = verified,
                    isSystemAdmin = isSystemAdmin,
                  )
                )
            }
        })
      }

  val changePassword: ServerEndpoint[Any, F] =
    AuthEndpoints.changePassword
      .serverSecurityLogic(validateSession)
      .serverLogic { user => request =>
        PasswordPolicy.validate(request.newPassword) match {
          case Left(msg) => Async[F].pure(Left(ErrorResponse(msg)))
          case Right(_)  =>
            // Verify the current password only when the account already uses password auth.
            // An OAuth-only account has no current password, so the set case skips this.
            val verifyCurrent: F[Either[ErrorResponse, Unit]] = user.authMethod match {
              case AuthMethod.Oidc     => Async[F].pure(Right(()))
              case AuthMethod.Password =>
                request.currentPassword match {
                  case None          => Async[F].pure(Left(ErrorResponse("Current password is required")))
                  case Some(current) =>
                    transact(userRepo.getPasswordHash(user.id)).flatMap {
                      case None       => Async[F].pure(Left(ErrorResponse("Unable to verify password")))
                      case Some(hash) =>
                        passwordAuth.checkPassword(current, hash).flatMap {
                          case false => Async[F].pure(Left(ErrorResponse("Current password is incorrect")))
                          case true  =>
                            passwordAuth.checkPassword(request.newPassword, hash).map {
                              case true =>
                                Left(ErrorResponse("New password must be different from your current password"))
                              case false => Right(())
                            }
                        }
                    }
                }
            }

            verifyCurrent.flatMap {
              case Left(err) => Async[F].pure(Left(err))
              case Right(_)  =>
                val outcome = user.authMethod match {
                  case AuthMethod.Oidc     => "set_password"
                  case AuthMethod.Password => "change_password"
                }
                passwordAuth.hashPassword(request.newPassword).flatMap { hash =>
                  transact(userRepo.setPasswordAndEnable(user.id, hash).flatMap {
                    case false => Left(ErrorResponse("Unable to update password")).pure[ConnectionIO]
                    case true  =>
                      auditLogRepo
                        .insert(
                          organizationId = None,
                          projectId = None,
                          userId = user.id,
                          action = AuditAction.Update,
                          entityType = EntityType.User,
                          entityId = user.id.value,
                          beforeValue = None,
                          afterValue = Some(s"""{"action":"$outcome"}"""),
                        )
                        .as(Right(()): Either[ErrorResponse, Unit])
                  }).flatMap {
                    case Left(err) => Async[F].pure(Left(err))
                    case Right(_)  =>
                      // Sign out every other device, and keep this browser signed in with a new refresh token.
                      for {
                        cookie <- refreshTokenService.replaceAllForUser(user.id)
                        now    <- Async[F].delay(Instant.now())
                        _      <- transact(sessionInvalidationRepo.invalidateAllForUser(user.id, now))
                      } yield Right(toCookieValueWithMeta(cookie))
                  }
                }
            }
        }
      }

  val getPreferences: ServerEndpoint[Any, F] =
    AuthEndpoints.getPreferences
      .serverSecurityLogic(validateSession)
      .serverLogic { user => _ =>
        transact(userPreferencesRepo.get(user.id)).map { prefOpt =>
          val theme = prefOpt.map(_.theme).getOrElse(Theme.Dark)
          Right(UserPreferencesResponse(theme = theme.toString.toLowerCase))
        }
      }

  val updatePreferences: ServerEndpoint[Any, F] =
    AuthEndpoints.updatePreferences
      .serverSecurityLogic(validateSession)
      .serverLogic { user => request =>
        val themeResult = request.theme.toLowerCase match {
          case "light" => Right(Theme.Light)
          case "dark"  => Right(Theme.Dark)
          case other   => Left(ErrorResponse(s"Invalid theme: $other. Must be 'light' or 'dark'."))
        }

        themeResult match {
          case Left(err)    => Async[F].pure(Left(err))
          case Right(theme) =>
            transact(userPreferencesRepo.upsert(user.id, theme)).map { _ =>
              Right(UserPreferencesResponse(theme = theme.toString.toLowerCase))
            }
        }
      }

  val permissionsMe: ServerEndpoint[Any, F] =
    AuthEndpoints.permissionsMe
      .serverSecurityLogic(validateSession)
      .serverLogic { user => orgId =>
        permissionService.getPermissions(user.id).map { allPermissions =>
          // Filter to only permissions for this org and convert to response format
          val orgPermissions = allPermissions
            .filter(_.scope.orgId == orgId)
            .map { perm =>
              val (scopeName, projectId, envId) = perm.scope match {
                case PermissionScope.Organization(_)          => ("organization", None, None)
                case PermissionScope.Project(_, pId)          => ("project", Some(pId), None)
                case PermissionScope.Environment(_, pId, eId) => ("environment", Some(pId), Some(eId))
              }
              UserPermission(
                action = Action.toDbKey(perm.action),
                scope = scopeName,
                projectId = projectId,
                environmentId = envId,
              )
            }
            .toList

          Right(UserPermissionsResponse(orgId, orgPermissions))
        }
      }

  val deletionPreview: ServerEndpoint[Any, F] =
    AuthEndpoints.deletionPreview
      .serverSecurityLogic(validateSession)
      .serverLogic { user => _ =>
        userDeletionService.previewDeletion(user.id).map(Right(_))
      }

  val deleteMe: ServerEndpoint[Any, F] =
    AuthEndpoints.deleteMe
      .serverSecurityLogic(validateSession)
      .serverLogic { user => request =>
        // Validate confirmation based on auth method
        val validationResult: F[Either[ErrorResponse, Unit]] = user.authMethod match {
          case AuthMethod.Password =>
            request.password match {
              case None           => Async[F].pure(Left(ErrorResponse("Password is required to delete account")))
              case Some(password) =>
                transact(userRepo.getPasswordHash(user.id)).flatMap {
                  case None       => Async[F].pure(Left(ErrorResponse("Unable to verify password")))
                  case Some(hash) =>
                    passwordAuth.checkPassword(password, hash).map {
                      case true  => Right(())
                      case false => Left(ErrorResponse("Invalid password"))
                    }
                }
            }
          case AuthMethod.Oidc =>
            request.email match {
              case None        => Async[F].pure(Left(ErrorResponse("Email is required to delete account")))
              case Some(email) =>
                if email.toLowerCase == user.email.toLowerCase then Async[F].pure(Right(()))
                else Async[F].pure(Left(ErrorResponse("Email does not match your account")))
            }
        }

        validationResult.flatMap {
          case Left(err) => Async[F].pure(Left(err))
          case Right(_)  =>
            val beforeJson = io.circe.syntax.EncoderOps(user).asJson.noSpaces
            userDeletionService
              .deleteUser(
                actorUserId = user.id,
                targetUserId = user.id,
                beforeJson = beforeJson,
              )
              .map(_.left.map(ErrorResponse(_)))
        }
      }

  val all: List[ServerEndpoint[Any, F]] =
    List(
      login,
      refresh,
      logout,
      logoutEverywhere,
      me,
      updateMe,
      changePassword,
      getPreferences,
      updatePreferences,
      permissionsMe,
      deletionPreview,
      deleteMe,
    )
}
