package yipada.admin.db.psql

import cats.effect.Clock
import cats.syntax.applicative.*
import cats.syntax.apply.*
import cats.syntax.functor.*
import cats.syntax.traverse.*
import org.typelevel.doobie.*
import org.typelevel.doobie.implicits.*
import yipada.admin.db.SegmentRepo
import yipada.core.model.*

class SegmentRepoPsql(clock: Clock[ConnectionIO] = Clock[ConnectionIO])
    extends SegmentRepo[ConnectionIO]
    with DoobieOps {

  private def insertRules(segmentId: SegmentId, rules: Seq[SegmentRule]): ConnectionIO[Unit] =
    rules.zipWithIndex.toList.flatTraverse { case (rule, ruleIndex) =>
      rule.conditions.toList.traverse { condition =>
        sql"""
        |insert into segment_rules (segment_id, rule_index, match_type, key, value)
        |values ($segmentId, $ruleIndex, ${condition.matchType}, ${condition.key}, ${condition.value})
        """.stripMargin.update.run
      }
    }.void

  private def deleteRules(segmentId: SegmentId): ConnectionIO[Unit] =
    sql"delete from segment_rules where segment_id = $segmentId".update.run.void

  private def getRules(segmentId: SegmentId): ConnectionIO[Seq[SegmentRule]] =
    sql"""
    |select rule_index, key, value, match_type from segment_rules
    |where segment_id = $segmentId
    |order by rule_index
    """.stripMargin.query[(Int, String, String, MatchType)].to[List].map { rows =>
      rows
        .groupBy(_._1) // Group by rule_index
        .toSeq
        .sortBy(_._1) // Sort by rule_index
        .map { case (_, conditions) =>
          SegmentRule(
            conditions = conditions.map { case (_, key, value, matchType) =>
              MatchCondition(key, value, matchType)
            }
          )
        }
    }

  override def insert(orgId: OrgId, projectId: ProjectId, data: SegmentData): ConnectionIO[Either[String, SegmentId]] =
    clock.realTimeInstant.flatMap { ts =>
      sql"""INSERT INTO segments (project_id, name, description, created_at, updated_at)
           |SELECT $projectId, ${data.name}, ${data.description}, $ts, $ts
           |FROM projects p
           |WHERE p.id = $projectId
           |  AND p.organization_id = $orgId
      """.stripMargin.update
        .withUniqueGeneratedKeys[SegmentId]("id")
        .flatMap { id =>
          insertRules(id, data.rules).map(_ => id)
        }
        .attemptSql
        .map(_.left.map(_.toString))
    }

  override def update(
      orgId: OrgId,
      projectId: ProjectId,
      id: SegmentId,
      data: SegmentData,
  ): ConnectionIO[Either[String, Boolean]] =
    clock.realTimeInstant.flatMap { ts =>
      sql"""UPDATE segments s
            |SET name = ${data.name}, description = ${data.description}, updated_at = $ts
            |FROM projects p
            |WHERE s.id = $id
            |  AND s.project_id = $projectId
            |  AND s.project_id = p.id
            |  AND p.organization_id = $orgId
      """.stripMargin.update.run.flatMap {
        // Only replace the rules when the segment was updated
        case 0 => false.pure[ConnectionIO]
        case _ => (deleteRules(id) *> insertRules(id, data.rules)).as(true)
      }.attemptSql
        .map(_.left.map(_.toString))
    }

  override def delete(orgId: OrgId, projectId: ProjectId, id: SegmentId): ConnectionIO[Int] =
    sql"""DELETE FROM segments s
         |USING projects p
         |WHERE s.id = $id
         |  AND s.project_id = $projectId
         |  AND s.project_id = p.id
         |  AND p.organization_id = $orgId""".stripMargin.update.run

  override def getById(orgId: OrgId, projectId: ProjectId, id: SegmentId): ConnectionIO[Option[Segment]] =
    sql"""SELECT s.id, s.name, s.description
         |FROM segments s
         |JOIN projects p ON s.project_id = p.id
         |WHERE s.id = $id
         |  AND s.project_id = $projectId
         |  AND p.organization_id = $orgId
    """.stripMargin.query[(SegmentId, String, Option[String])].option.flatMap {
      case Some((segmentId, name, description)) =>
        getRules(segmentId).map { rules =>
          Some(
            Segment(
              segmentId,
              SegmentData(
                name = name,
                description = description,
                rules = rules,
              ),
            )
          )
        }
      case None => org.typelevel.doobie.free.connection.pure(None)
    }

  override def listByProjectId(orgId: OrgId, projectId: ProjectId): ConnectionIO[List[Segment]] =
    sql"""SELECT s.id, s.name, s.description
         |FROM segments s
         |JOIN projects p ON s.project_id = p.id
         |WHERE s.project_id = $projectId
         |  AND p.organization_id = $orgId
         |ORDER BY s.name
    """.stripMargin.query[(SegmentId, String, Option[String])].to[List].flatMap { rows =>
      rows.traverse { case (segmentId, name, description) =>
        getRules(segmentId).map { rules =>
          Segment(
            segmentId,
            SegmentData(
              name = name,
              description = description,
              rules = rules,
            ),
          )
        }
      }
    }
}
