import { get, post, put, del } from './client';
import type { Segment, SegmentData, Id } from './types';

export async function getSegments(orgId: Id, projectId: Id): Promise<Segment[]> {
  return get<Segment[]>(`/orgs/${orgId}/projects/${projectId}/segments`);
}

export async function getSegment(orgId: Id, projectId: Id, segmentId: Id): Promise<Segment> {
  return get<Segment>(`/orgs/${orgId}/projects/${projectId}/segments/${segmentId}`);
}

export async function createSegment(orgId: Id, projectId: Id, data: SegmentData): Promise<Id> {
  return post<Id>(`/orgs/${orgId}/projects/${projectId}/segments`, data);
}

export async function updateSegment(orgId: Id, projectId: Id, segmentId: Id, data: SegmentData): Promise<void> {
  return put<void>(`/orgs/${orgId}/projects/${projectId}/segments/${segmentId}`, data);
}

export async function deleteSegment(orgId: Id, projectId: Id, segmentId: Id): Promise<void> {
  return del(`/orgs/${orgId}/projects/${projectId}/segments/${segmentId}`);
}
