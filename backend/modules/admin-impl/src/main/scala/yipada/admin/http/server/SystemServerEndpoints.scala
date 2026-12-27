package yipada.admin.http.server

import cats.effect.{Async, Clock}
import cats.syntax.all.*
import cats.~>
import io.circe.syntax.*
import org.typelevel.doobie.ConnectionIO
import sttp.tapir.server.ServerEndpoint
import yipada.admin.auth.{AuthenticatedUser, UserDeletionService}
import yipada.admin.db.{PasswordResetRepo, SystemAdminRepo, SystemRepo, UserRepo}
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse
import yipada.admin.http.endpoints.SystemEndpoints
import yipada.admin.http.endpoints.SystemEndpoints.*
import yipada.admin.model.AuthMethod
import yipada.core.model.UserId

import java.time.temporal.ChronoUnit

class SystemServerEndpoints[F[_]: Async](
    systemRepo: SystemRepo[ConnectionIO],
    systemAdminRepo: SystemAdminRepo[ConnectionIO],
    userRepo: UserRepo[ConnectionIO],
    userDeletionService: UserDeletionService[F],
    passwordResetRepo: PasswordResetRepo[ConnectionIO],
    securityLogic: String => F[Either[ErrorResponse, AuthenticatedUser]],
    transact: ConnectionIO ~> F,
    baseUrl: String,
) {

  private def requireSystemAdmin[A](
      user: AuthenticatedUser
  )(action: => F[Either[ErrorResponse, A]]): F[Either[ErrorResponse, A]] =
    transact(systemAdminRepo.isSystemAdmin(user.id)).flatMap {
      case true  => action
      case false => Async[F].pure(Left(ErrorResponse("System admin access required")))
    }

  val getStats: ServerEndpoint[Any, F] =
    SystemEndpoints.getStats
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => _ =>
        requireSystemAdmin(user) {
          transact(systemRepo.getStats).map { stats =>
            Right(
              SystemStatsResponse(
                totalOrganizations = stats.totalOrganizations,
                totalProjects = stats.totalProjects,
                totalFlags = stats.totalFlags,
                totalEnvironments = stats.totalEnvironments,
                totalUsers = stats.totalUsers,
                activeSseConnections = stats.activeSseConnections,
              )
            )
          }
        }
      }

  val getUsers: ServerEndpoint[Any, F] =
    SystemEndpoints.getUsers
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => params =>
        requireSystemAdmin(user) {
          transact(systemRepo.getUsers(params.limit, params.offset)).map { result =>
            Right(
              PaginatedUsersResponse(
                items = result.items.map { u =>
                  SystemUserResponse(
                    id = u.id,
                    email = u.email,
                    firstName = u.firstName,
                    lastName = u.lastName,
                    authMethod = u.authMethod,
                    createdAt = u.createdAt,
                    organizationCount = u.organizationCount,
                    lastActiveAt = u.lastActiveAt,
                  )
                },
                total = result.total,
              )
            )
          }
        }
      }

  val getOrganizations: ServerEndpoint[Any, F] =
    SystemEndpoints.getOrganizations
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => params =>
        requireSystemAdmin(user) {
          transact(systemRepo.getOrganizations(params.limit, params.offset)).map { result =>
            Right(
              PaginatedOrganizationsResponse(
                items = result.items.map { o =>
                  SystemOrganizationResponse(
                    id = o.id,
                    name = o.name,
                    projectCount = o.projectCount,
                    userCount = o.userCount,
                    createdAt = o.createdAt,
                  )
                },
                total = result.total,
              )
            )
          }
        }
      }

  val getConnections: ServerEndpoint[Any, F] =
    SystemEndpoints.getConnections
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => params =>
        requireSystemAdmin(user) {
          transact(systemRepo.getConnections(params.limit, params.offset, params.organizationId)).map { result =>
            Right(
              PaginatedConnectionsResponse(
                items = result.items.map { c =>
                  SystemConnectionResponse(
                    id = c.id,
                    organizationId = c.organizationId,
                    organizationName = c.organizationName,
                    projectId = c.projectId,
                    projectName = c.projectName,
                    environmentId = c.environmentId,
                    environmentName = c.environmentName,
                    sdkName = c.sdkName,
                    sdkVersion = c.sdkVersion,
                    connectedAt = c.connectedAt,
                    ipAddress = c.ipAddress,
                  )
                },
                total = result.total,
              )
            )
          }
        }
      }

  val getOrgUsage: ServerEndpoint[Any, F] =
    SystemEndpoints.getOrgUsage
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => orgId =>
        requireSystemAdmin(user) {
          for {
            orgOpt       <- transact(systemRepo.getOrganizationById(orgId))
            usageHistory <- transact(systemRepo.getOrgUsageHistory(orgId))
            activeConns  <- transact(systemRepo.getActiveConnectionCountByOrg(orgId))
          } yield orgOpt match {
            case None             => Left(ErrorResponse("Organization not found"))
            case Some((id, name)) =>
              // Split into current month and previous months
              val (current, previous) = usageHistory match {
                case head :: tail => (head, tail)
                case Nil          =>
                  // No usage data, return empty current month
                  val now = java.time.YearMonth.now()
                  (yipada.admin.db.OrgUsageRow(now.toString, 0L, 0L, 0L, 0L, 0L, 0L), Nil)
              }

              Right(
                OrgUsageResponse(
                  organizationId = id,
                  organizationName = name,
                  currentMonth = MonthlyUsageDetail(
                    yearMonth = current.yearMonth,
                    totalRequests = current.totalRequests,
                    singleFlagRequests = current.singleFlagRequests,
                    bulkFlagRequests = current.bulkFlagRequests,
                    completedSseSessions = current.completedSseSessions,
                    sseConnectionHours = BigDecimal(current.sseConnectionSeconds) / 3600,
                    sseEvents = current.sseEvents,
                  ),
                  previousMonths = previous.map { row =>
                    MonthlyUsageDetail(
                      yearMonth = row.yearMonth,
                      totalRequests = row.totalRequests,
                      singleFlagRequests = row.singleFlagRequests,
                      bulkFlagRequests = row.bulkFlagRequests,
                      completedSseSessions = row.completedSseSessions,
                      sseConnectionHours = BigDecimal(row.sseConnectionSeconds) / 3600,
                      sseEvents = row.sseEvents,
                    )
                  },
                  activeConnections = activeConns,
                )
              )
          }
        }
      }

  val getOrgTelemetry: ServerEndpoint[Any, F] =
    SystemEndpoints.getOrgTelemetry
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => orgId =>
        requireSystemAdmin(user) {
          for {
            orgOpt    <- transact(systemRepo.getOrganizationById(orgId))
            telemetry <- transact(systemRepo.getOrgTelemetry(orgId))
            platforms <- transact(systemRepo.getOrgPlatforms(orgId))
          } yield orgOpt match {
            case None             => Left(ErrorResponse("Organization not found"))
            case Some((id, name)) =>
              val totalRequests = telemetry.map(_.requestCount).sum
              Right(
                OrgTelemetryResponse(
                  organizationId = id,
                  organizationName = name,
                  sdks = telemetry.map { row =>
                    SdkSummary(
                      sdkName = row.sdkName,
                      sdkVersion = row.sdkVersion,
                      clientType = row.clientType,
                      requestCount = row.requestCount,
                      firstSeenAt = row.firstSeenAt,
                      lastSeenAt = row.lastSeenAt,
                    )
                  },
                  platforms = platforms.map { row =>
                    PlatformSummary(
                      os = row.os,
                      arch = row.arch,
                      count = row.count,
                    )
                  },
                  totalRequestCount = totalRequests,
                )
              )
          }
        }
      }

  val getDashboard: ServerEndpoint[Any, F] =
    SystemEndpoints.getDashboard
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => _ =>
        requireSystemAdmin(user) {
          for {
            stats       <- transact(systemRepo.getStats)
            usage       <- transact(systemRepo.getUsageTrends)
            daily       <- transact(systemRepo.getDailyRequests(7))
            growth      <- transact(systemRepo.getGrowthMetrics)
            topOrgs     <- transact(systemRepo.getTopOrganizations(5))
            topProjects <- transact(systemRepo.getTopProjects(5))
            sdkInsights <- transact(systemRepo.getSdkInsights)
          } yield {
            // Calculate week-over-week change
            val prevWeekRequests   = usage.requestsLastMonth // Use last month as proxy for comparison
            val weekOverWeekChange =
              if (prevWeekRequests > 0)
                Some(((usage.requestsThisWeek - prevWeekRequests).toDouble / prevWeekRequests) * 100)
              else None

            // For peak connections, we use current active count (true historical peak would require schema changes)
            val activeConnections = stats.activeSseConnections

            Right(
              SystemDashboardResponse(
                stats = SystemStatsResponse(
                  totalOrganizations = stats.totalOrganizations,
                  totalProjects = stats.totalProjects,
                  totalFlags = stats.totalFlags,
                  totalEnvironments = stats.totalEnvironments,
                  totalUsers = stats.totalUsers,
                  activeSseConnections = stats.activeSseConnections,
                ),
                usage = UsageTrendsSection(
                  requestsToday = usage.requestsToday,
                  requestsThisWeek = usage.requestsThisWeek,
                  requestsThisMonth = usage.requestsThisMonth,
                  requestsLastMonth = usage.requestsLastMonth,
                  weekOverWeekChangePercent = weekOverWeekChange,
                  dailyRequests = daily.map(d => DailyRequestCount(d.date, d.requestCount)),
                  peakConnectionsToday = activeConnections,
                  peakConnectionsThisWeek = activeConnections,
                ),
                growth = GrowthMetricsSection(
                  newOrgsThisMonth = growth.newOrgsThisMonth,
                  newOrgsLastMonth = growth.newOrgsLastMonth,
                  newUsersThisMonth = growth.newUsersThisMonth,
                  newUsersLastMonth = growth.newUsersLastMonth,
                  newFlagsThisMonth = growth.newFlagsThisMonth,
                  newFlagsLastMonth = growth.newFlagsLastMonth,
                ),
                topLists = TopListsSection(
                  topOrgsByRequests =
                    topOrgs.map(o => OrgRequestCount(o.organizationId, o.organizationName, o.requestCount)),
                  topProjectsByRequests = topProjects
                    .map(p => ProjectRequestCount(p.projectId, p.projectName, p.organizationName, p.requestCount)),
                ),
                sdkInsights = SdkInsightsSection(
                  sdkDistribution =
                    sdkInsights.distribution.map(s => SdkDistributionEntry(s.sdkName, s.requestCount, s.percentage)),
                  uniqueSdkVersionCount = sdkInsights.uniqueVersionCount,
                ),
              )
            )
          }
        }
      }

  val deletionPreview: ServerEndpoint[Any, F] =
    SystemEndpoints.deletionPreview
      .serverSecurityLogic(securityLogic)
      .serverLogic { actor => targetUserIdInt =>
        requireSystemAdmin(actor) {
          UserId.either(targetUserIdInt) match {
            case Left(_)             => Async[F].pure(Left(ErrorResponse("Invalid user ID")))
            case Right(targetUserId) =>
              transact(userRepo.getById(targetUserId)).flatMap {
                case None    => Async[F].pure(Left(ErrorResponse("User not found")))
                case Some(_) => userDeletionService.previewDeletion(targetUserId).map(Right(_))
              }
          }
        }
      }

  val deleteUser: ServerEndpoint[Any, F] =
    SystemEndpoints.deleteUser
      .serverSecurityLogic(securityLogic)
      .serverLogic { actor => targetUserIdInt =>
        requireSystemAdmin(actor) {
          UserId.either(targetUserIdInt) match {
            case Left(_)             => Async[F].pure(Left(ErrorResponse("Invalid user ID")))
            case Right(targetUserId) =>
              if targetUserId == actor.id then
                Async[F].pure(Left(ErrorResponse("Use /auth/me to delete your own account")))
              else
                transact(userRepo.getById(targetUserId)).flatMap {
                  case None         => Async[F].pure(Left(ErrorResponse("User not found")))
                  case Some(target) =>
                    val beforeJson = io.circe.Json
                      .obj(
                        "id"         -> io.circe.Json.fromInt(target.id.value),
                        "email"      -> io.circe.Json.fromString(target.data.details.email.value),
                        "firstName"  -> target.data.details.firstName.asJson,
                        "lastName"   -> target.data.details.lastName.asJson,
                        "authMethod" -> target.data.authMethod.toString.asJson,
                        "externalId" -> target.data.externalId.asJson,
                      )
                      .noSpaces
                    userDeletionService
                      .deleteUser(actor.id, targetUserId, beforeJson)
                      .map(_.left.map(ErrorResponse(_)))
                }
          }
        }
      }

  val createPasswordResetLink: ServerEndpoint[Any, F] =
    SystemEndpoints.createPasswordResetLink
      .serverSecurityLogic(securityLogic)
      .serverLogic { actor => targetUserIdInt =>
        requireSystemAdmin(actor) {
          UserId.either(targetUserIdInt) match {
            case Left(_)             => Async[F].pure(Left(ErrorResponse("Invalid user ID")))
            case Right(targetUserId) =>
              transact(userRepo.getById(targetUserId)).flatMap {
                case None => Async[F].pure(Left(ErrorResponse("User not found")))
                case Some(target) if target.data.authMethod != AuthMethod.Password =>
                  Async[F].pure(Left(ErrorResponse("This user signs in with SSO and has no password to reset")))
                case Some(_) =>
                  Clock[F].realTimeInstant.flatMap { now =>
                    val expiresAt = now.plus(PasswordResetServerEndpoints.expirationHours, ChronoUnit.HOURS)
                    transact(passwordResetRepo.create(targetUserId, actor.id, expiresAt)).map {
                      case Left(err)         => Left(ErrorResponse(err))
                      case Right((_, token)) =>
                        Right(
                          PasswordResetLinkResponse(PasswordResetServerEndpoints.resetUrl(baseUrl, token), expiresAt)
                        )
                    }
                  }
              }
          }
        }
      }

  val all: List[ServerEndpoint[Any, F]] =
    List(
      getStats,
      getUsers,
      getOrganizations,
      getConnections,
      getOrgUsage,
      getOrgTelemetry,
      getDashboard,
      deletionPreview,
      deleteUser,
      createPasswordResetLink,
    )
}
