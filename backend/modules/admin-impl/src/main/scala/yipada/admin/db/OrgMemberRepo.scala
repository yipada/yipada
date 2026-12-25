package yipada.admin.db

import yipada.core.model.{OrgId, UserId}

trait OrgMemberRepo[F[_]] {
  def addMember(orgId: OrgId, userId: UserId): F[Unit]
  def removeMember(orgId: OrgId, userId: UserId): F[Boolean]
  def isMember(orgId: OrgId, userId: UserId): F[Boolean]
  def listByUserId(userId: UserId): F[List[OrgId]]
  def countMembers(orgId: OrgId): F[Int]
}
