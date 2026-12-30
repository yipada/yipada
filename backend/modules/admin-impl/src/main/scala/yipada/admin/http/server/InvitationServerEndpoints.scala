package yipada.admin.http.server

import cats.effect.{Async, Clock}
import cats.syntax.all.*
import cats.~>
import org.typelevel.doobie.ConnectionIO
import org.typelevel.log4cats.Logger
import sttp.tapir.server.ServerEndpoint
import yipada.admin.auth.*
import yipada.admin.db.{GroupPermissionRepo, GroupRepo, InvitationRepo, OrgMemberRepo, OrganizationRepo, UserRepo}
import yipada.admin.email.{EmailService, InvitationEmailData}
import yipada.admin.http.endpoints.*
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse
import yipada.admin.model.Invitation
import yipada.core.model.{Email, GroupId, OrgId, UserId}

import java.time.Instant
import java.time.temporal.ChronoUnit

class InvitationServerEndpoints[F[_]: Async: Logger](
    invitationRepo: InvitationRepo[ConnectionIO],
    orgRepo: OrganizationRepo[ConnectionIO],
    userRepo: UserRepo[ConnectionIO],
    groupRepo: GroupRepo[ConnectionIO],
    groupPermissionRepo: GroupPermissionRepo[ConnectionIO],
    orgMemberRepo: OrgMemberRepo[ConnectionIO],
    passwordAuth: PasswordAuth[F],
    emailService: EmailService[F],
    permissionChecks: PermissionChecks[F],
    permissionService: PermissionService[F],
    securityLogic: String => F[Either[ErrorResponse, AuthenticatedUser]],
    transact: ConnectionIO ~> F,
    baseUrl: String = "",
) {

  private val logger = Logger[F]

  private val defaultExpirationDays = 7

  private def inviteUrlFor(token: String): String = s"$baseUrl/invite/$token"

  private def listGranted(orgId: OrgId, groupIds: List[GroupId]): ConnectionIO[List[(Action, PermissionScope)]] =
    groupIds.flatTraverse(groupPermissionRepo.listGroupActions(orgId, _))

  private def createInvitationRecord(
      orgId: OrgId,
      email: Email,
      groupIds: List[GroupId],
      inviterId: UserId,
  ): F[Either[ErrorResponse, CreateInvitationResponse]] = {
    val expiresAt = Instant.now().plus(defaultExpirationDays, ChronoUnit.DAYS)
    transact(
      invitationRepo.create(orgId, email, groupIds, inviterId, expiresAt)
    ).map {
      case Right((id, token)) =>
        Right(CreateInvitationResponse(id, token, inviteUrlFor(token), emailSent = false))
      case Left(err) =>
        Left(ErrorResponse(err))
    }
  }

  private def createInvitationAndSendEmail(
      orgId: OrgId,
      email: Email,
      groupIds: List[GroupId],
      inviterId: UserId,
  ): F[Either[ErrorResponse, CreateInvitationResponse]] =
    // Get org name and inviter email for the email
    transact {
      for {
        orgOpt     <- orgRepo.getById(orgId)
        inviterOpt <- userRepo.getById(inviterId)
      } yield (orgOpt, inviterOpt)
    }.flatMap {
      case (Some(org), Some(inviter)) =>
        createInvitationRecord(orgId, email, groupIds, inviterId).flatMap {
          case Right(response) =>
            // A failed email does not fail the invitation: the inviter can share the link instead
            val emailData = InvitationEmailData(
              recipientEmail = email.value,
              inviteUrl = response.inviteUrl,
              organizationName = org.data.name,
              inviterFirstName = inviter.data.details.firstName,
              inviterLastName = inviter.data.details.lastName,
            )
            emailService
              .sendInvitation(emailData)
              .flatMap {
                case Right(_) if emailService.isEnabled =>
                  logger.info(s"Invitation email sent to $email for org ${org.data.name}").as(true)
                case Right(_) =>
                  Async[F].pure(false)
                case Left(err) =>
                  logger.warn(s"Failed to send invitation email: $err").as(false)
              }
              .map(sent => Right(response.copy(emailSent = sent)))
          case Left(err) =>
            Async[F].pure(Left(err))
        }
      case _ =>
        Async[F].pure(Left(ErrorResponse("Organization or inviter not found")))
    }

  // ============================================================================
  // AUTHENTICATED ENDPOINTS
  // ============================================================================

  val createInvitation: ServerEndpoint[Any, F] =
    InvitationEndpoints.createInvitation
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, request) =>
        permissionChecks.requireOrgPermission(user, orgId)(Action.Org.MemberManage) {
          if request.groupIds.isEmpty then Async[F].pure(Left(ErrorResponse("At least one group is required")))
          else
            // Validate all groups exist and belong to this org
            transact(request.groupIds.traverse(gid => groupRepo.getById(orgId, gid))).flatMap { groups =>
              val allValid = groups.forall(_.isDefined)
              if !allValid then Async[F].pure(Left(ErrorResponse("One or more groups not found")))
              else {
                transact(listGranted(orgId, request.groupIds)).flatMap { granted =>
                  permissionChecks.requireGrantable(user, granted) {
                    // Check if user with this email is already a member of the org
                    transact(userRepo.findByEmail(request.email)).flatMap {
                      case Some(existingUser) =>
                        transact(orgMemberRepo.isMember(orgId, existingUser.id)).flatMap { isMember =>
                          if isMember then
                            Async[F].pure(Left(ErrorResponse("This user is already a member of the organization")))
                          else createInvitationAndSendEmail(orgId, request.email, request.groupIds, user.id)
                        }
                      case None =>
                        createInvitationAndSendEmail(orgId, request.email, request.groupIds, user.id)
                    }
                  }
                }
              }
            }
        }
      }

  val listInvitations: ServerEndpoint[Any, F] =
    InvitationEndpoints.listInvitations
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => orgId =>
        permissionChecks.requireOrgPermission(user, orgId)(Action.Org.MemberManage) {
          Clock[F].realTimeInstant.flatMap { now =>
            transact {
              for {
                invitations <- invitationRepo.listByOrg(orgId)
                responses   <- invitations.traverse { inv =>
                  for {
                    groupNames <- inv.groupIds.traverse(gid => groupRepo.getById(orgId, gid).map(_.map(_.name)))
                    granted    <- listGranted(orgId, inv.groupIds)
                  } yield granted -> InvitationListResponse(
                    id = inv.id,
                    email = inv.email.value,
                    groupIds = inv.groupIds,
                    groupNames = groupNames.flatten,
                    createdAt = inv.createdAt,
                    expiresAt = inv.expiresAt,
                    accepted = inv.isAccepted,
                    inviteUrl = Option.unless(inv.isAccepted || inv.isExpired(now))(inviteUrlFor(inv.token)),
                  )
                }
              } yield responses
            }.flatMap(_.traverse { case (granted, response) =>
              // Anyone with the link can accept it, so it is only shown to users who could have sent the invitation
              permissionChecks.holdsAll(user, granted).map {
                case true  => response
                case false => response.copy(inviteUrl = None)
              }
            }).map(Right(_))
          }
        }
      }

  val deleteInvitation: ServerEndpoint[Any, F] =
    InvitationEndpoints.deleteInvitation
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, invitationId) =>
        permissionChecks.requireOrgPermission(user, orgId)(Action.Org.MemberManage) {
          transact(invitationRepo.getById(invitationId)).flatMap {
            case None =>
              Async[F].pure(Left(ErrorResponse("Invitation not found")))
            case Some(inv) if inv.organizationId != orgId =>
              Async[F].pure(Left(ErrorResponse("Invitation not found")))
            case Some(_) =>
              transact(invitationRepo.delete(invitationId)).map {
                case true  => Right(())
                case false => Left(ErrorResponse("Failed to delete invitation"))
              }
          }
        }
      }

  val resendInvitation: ServerEndpoint[Any, F] =
    InvitationEndpoints.resendInvitation
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, invitationId) =>
        permissionChecks.requireOrgPermission(user, orgId)(Action.Org.MemberManage) {
          transact(invitationRepo.getById(invitationId)).flatMap {
            case None =>
              Async[F].pure(Left(ErrorResponse("Invitation not found")))
            case Some(inv) if inv.organizationId != orgId =>
              Async[F].pure(Left(ErrorResponse("Invitation not found")))
            case Some(inv) if inv.isAccepted =>
              Async[F].pure(Left(ErrorResponse("Invitation has already been accepted")))
            case Some(_) if !emailService.isEnabled =>
              Async[F].pure(
                Left(ErrorResponse("Email is not set up on this server. Share the invitation link instead."))
              )
            case Some(inv) =>
              // Get org and inviter for the email
              transact {
                for {
                  orgOpt     <- orgRepo.getById(orgId)
                  inviterOpt <- userRepo.getById(inv.invitedBy)
                } yield (orgOpt, inviterOpt)
              }.flatMap {
                case (Some(org), Some(inviter)) =>
                  val inviteUrl = inviteUrlFor(inv.token)
                  val emailData = InvitationEmailData(
                    recipientEmail = inv.email.value,
                    inviteUrl = inviteUrl,
                    organizationName = org.data.name,
                    inviterFirstName = inviter.data.details.firstName,
                    inviterLastName = inviter.data.details.lastName,
                  )
                  emailService
                    .sendInvitation(emailData)
                    .flatMap {
                      case Right(_) =>
                        logger.info(s"Invitation email resent to ${inv.email} for org ${org.data.name}") *>
                          Async[F].pure(Right(()))
                      case Left(err) =>
                        logger.warn(s"Failed to resend invitation email: $err") *>
                          Async[F].pure(Left(ErrorResponse(s"Failed to send email: $err")))
                    }
                case _ =>
                  Async[F].pure(Left(ErrorResponse("Organization or inviter not found")))
              }
          }
        }
      }

  // ============================================================================
  // PUBLIC ENDPOINTS
  // ============================================================================

  val getInvitationByToken: ServerEndpoint[Any, F] =
    InvitationEndpoints.getInvitationByToken.serverLogic { token =>
      transact {
        for {
          invOpt <- invitationRepo.getByToken(token)
          result <- invOpt match {
            case None      => None.pure[ConnectionIO]
            case Some(inv) =>
              for {
                orgOpt     <- orgRepo.getById(inv.organizationId)
                inviterOpt <- userRepo.getById(inv.invitedBy)
                inviteeOpt <- userRepo.findByEmail(inv.email)
                groupNames <- inv.groupIds.traverse(gid =>
                  groupRepo.getById(inv.organizationId, gid).map(_.map(_.name))
                )
              } yield (orgOpt, inviterOpt) match {
                case (Some(org), Some(inviter)) =>
                  val description =
                    if groupNames.flatten.isEmpty then "Group membership"
                    else s"Groups: ${groupNames.flatten.mkString(", ")}"
                  Some(
                    InvitationDetailsResponse(
                      organizationName = org.data.name,
                      email = inv.email.value,
                      accessDescription = description,
                      expiresAt = inv.expiresAt,
                      invitedByEmail = inviter.data.details.email.value,
                      accountExists = inviteeOpt.isDefined,
                    )
                  )
                case _ => None
              }
          }
        } yield result
      }.map {
        case Some(details) => Right(details)
        case None          => Left(ErrorResponse("Invitation not found or expired"))
      }
    }

  val acceptInvitation: ServerEndpoint[Any, F] =
    InvitationEndpoints.acceptInvitation.serverLogic { case (token, request) =>
      Clock[F].realTimeInstant.flatMap { ts =>
        transact(invitationRepo.getByToken(token)).flatMap {
          case None =>
            Async[F].pure(Left(ErrorResponse("Invitation not found")))
          case Some(inv) if inv.isAccepted =>
            Async[F].pure(Left(ErrorResponse("Invitation has already been accepted")))
          case Some(inv) if inv.isExpired(ts) =>
            Async[F].pure(Left(ErrorResponse("Invitation has expired")))
          case Some(inv) =>
            // Check if user with this email already exists
            transact(userRepo.findByEmail(inv.email)).flatMap {
              case Some(_) =>
                // Holding the link does not prove who owns the account, so its owner has to sign in and join
                Async[F].pure(Left(ErrorResponse("An account with this email already exists. Sign in to join.")))
              case None =>
                // Validate password and create new user
                PasswordPolicy.validate(request.password) match {
                  case Left(err) => Async[F].pure(Left(ErrorResponse(err)))
                  case Right(_)  =>
                    for {
                      hash   <- passwordAuth.hashPassword(request.password)
                      result <- transact(
                        userRepo.createPasswordUser(inv.email, hash, request.firstName, request.lastName)
                      )
                      finalResult <- result match {
                        case Left(err) =>
                          Async[F].pure(Left(ErrorResponse(err)))
                        case Right(userId) =>
                          // Auto-verify email since they proved access by clicking the invite link
                          transact(userRepo.setEmailVerified(userId, true)) >>
                            addUserToGroupsAndAccept(userId, inv)
                      }
                    } yield finalResult
                }
            }
        }
      }
    }

  private def addUserToGroupsAndAccept(
      userId: UserId,
      inv: Invitation,
  ): F[Either[ErrorResponse, AcceptInvitationResponse]] =
    transact {
      for {
        _ <- orgMemberRepo.addMember(inv.organizationId, userId)
        _ <- inv.groupIds.traverse_(gid => groupRepo.addMember(inv.organizationId, gid, userId))
        _ <- invitationRepo.markAccepted(inv.id, userId)
      } yield ()
    }.flatMap { _ =>
      permissionService
        .invalidateUser(userId)
        .as(
          Right(
            AcceptInvitationResponse(
              userId = userId,
              organizationId = inv.organizationId,
              message = "Successfully joined the organization",
            )
          )
        )
    }

  // Authenticated accept for logged-in users
  val acceptInvitationAuthenticated: ServerEndpoint[Any, F] =
    InvitationEndpoints.acceptInvitationAuthenticated
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => token =>
        Clock[F].realTimeInstant.flatMap { ts =>
          transact(invitationRepo.getByToken(token)).flatMap {
            case None =>
              Async[F].pure(Left(ErrorResponse("Invitation not found")))
            case Some(inv) if inv.isAccepted =>
              Async[F].pure(Left(ErrorResponse("Invitation has already been accepted")))
            case Some(inv) if inv.isExpired(ts) =>
              Async[F].pure(Left(ErrorResponse("Invitation has expired")))
            case Some(inv) =>
              // Get the authenticated user's email and verify it matches the invitation
              transact(userRepo.getById(user.id)).flatMap {
                case None =>
                  Async[F].pure(Left(ErrorResponse("User not found")))
                case Some(userRecord) if userRecord.data.details.email != inv.email =>
                  Async[F].pure(
                    Left(ErrorResponse(s"This invitation was sent to ${inv.email}, not your email address"))
                  )
                case Some(_) =>
                  addUserToGroupsAndAccept(user.id, inv)
              }
          }
        }
      }

  val all: List[ServerEndpoint[Any, F]] = List(
    createInvitation,
    listInvitations,
    deleteInvitation,
    resendInvitation,
    getInvitationByToken,
    acceptInvitation,
    acceptInvitationAuthenticated,
  )
}
