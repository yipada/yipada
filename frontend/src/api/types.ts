/**
 * API Types - Re-exported from generated OpenAPI types
 *
 * Run `npm run generate:api` after backend API changes to regenerate.
 */
import type { components } from './generated';

// =============================================================================
// Base types
// =============================================================================
export type Id = number;
export type Key = string; // non-empty, validated on backend

// =============================================================================
// Generated schema types (from OpenAPI)
// =============================================================================

// Auth types
export type LoginRequest = components['schemas']['LoginRequest'];
export type SessionTokenResponse = components['schemas']['SessionTokenResponse'];
export type SetupStatusResponse = components['schemas']['SetupStatusResponse'];
export type SetupRequest = components['schemas']['SetupRequest'];
export type SetupResponse = components['schemas']['SetupResponse'];

// UserInfoResponse - includes emailVerified and isSystemAdmin
export type UserInfoResponse = components['schemas']['UserInfoResponse'];

// Organization types
export type OrganizationData = components['schemas']['OrganizationData'];
export type Organization = components['schemas']['Organization'];
export type OrgMemberInfo = components['schemas']['OrgMemberInfo'];
export type GroupSummary = components['schemas']['GroupSummary'];
export type PaginatedMembersResponse = components['schemas']['PaginatedMembersResponse'];

// Group types
export type Group = components['schemas']['GroupResponse'];
export type GroupMember = components['schemas']['GroupMemberResponse'];
export type GroupPermission = components['schemas']['GroupPermissionResponse'];
export type PaginatedGroupMembersResponse = components['schemas']['PaginatedGroupMembersResponse'];
export type GroupPermissionEntry = components['schemas']['GroupPermissionEntry'];
export type UpdateGroupPermissionsRequest = components['schemas']['UpdateGroupPermissionsRequest'];
export type CreateGroupRequest = components['schemas']['CreateGroupRequest'];
export type UpdateGroupRequest = components['schemas']['UpdateGroupRequest'];

// Invitation types
export type Invitation = components['schemas']['InvitationListResponse'];
export type InvitationCreateRequest = components['schemas']['CreateInvitationRequest'];
export type InvitationCreateResponse = components['schemas']['CreateInvitationResponse'];
export type InvitationDetails = components['schemas']['InvitationDetailsResponse'];
export type AcceptInvitationRequest = components['schemas']['AcceptInvitationRequest'];
export type AcceptInvitationResponse = components['schemas']['AcceptInvitationResponse'];

// Password reset types
export type PasswordResetInfoResponse = components['schemas']['PasswordResetInfoResponse'];
export type SetPasswordRequest = components['schemas']['SetPasswordRequest'];
export type SetPasswordResponse = components['schemas']['SetPasswordResponse'];

// Authenticated set/change password
export type ChangePasswordRequest = components['schemas']['ChangePasswordRequest'];

// OAuth account-linking types

// Email confirmation types
export type EmailConfirmationInfoResponse = components['schemas']['EmailConfirmationInfoResponse'];
export type ConfirmEmailResponse = components['schemas']['ConfirmEmailResponse'];
export type EmailVerificationStatusResponse = components['schemas']['EmailVerificationStatusResponse'];

// Project types
export type FlagKeyStyle = components['schemas']['FlagKeyStyle'];
export type ProjectData = components['schemas']['ProjectData'];
export type CreateProjectRequest = components['schemas']['CreateProjectRequest'];
export type Project = components['schemas']['Project'];

// Environment types
export type EnvironmentData = components['schemas']['EnvironmentData'];
export type Environment = components['schemas']['Environment'];

// Feature flag types
export type FeatureFlagData = components['schemas']['FeatureFlagData'];
export type FeatureFlag = components['schemas']['FeatureFlag'];
export type FlagValueType = components['schemas']['FlagValueType'];
export type PaginatedFlagsResponse = components['schemas']['PaginatedFlagsResponse'];

// Segment types
export type SegmentRule = components['schemas']['SegmentRule'];
export type SegmentData = components['schemas']['SegmentData'];
export type Segment = components['schemas']['Segment'];

// Webhook types
export type WebhookEventType = NonNullable<components['schemas']['CreateWebhookRequest']['eventTypes']>[number];
export type ProjectWebhook = components['schemas']['WebhookResponse'];
export type CreateProjectWebhookRequest = components['schemas']['CreateWebhookRequest'];
export type UpdateProjectWebhookRequest = components['schemas']['UpdateWebhookRequest'];
export type WebhookSecretResponse = components['schemas']['WebhookSecretResponse'];
export type WebhookAbortRotationResponse = components['schemas']['WebhookAbortRotationResponse'];
export type WebhookCompleteRotationResponse = components['schemas']['WebhookCompleteRotationResponse'];
export type RotateWebhookSecretRequest = components['schemas']['RotateWebhookSecretRequest'];
export type WebhookDraftTestRequest = components['schemas']['WebhookDraftTestRequest'];
export type WebhookTestResponse = components['schemas']['WebhookTestResponse'];
export type DeliveryLogEntryResponse = components['schemas']['DeliveryLogEntryResponse'];
export type PaginatedDeliveryLogResponse = components['schemas']['PaginatedDeliveryLogResponse'];
export type DeliveryAttemptResponse = components['schemas']['DeliveryAttemptResponse'];

// Slack integration types
export type SlackIntegration = components['schemas']['SlackIntegrationResponse'];
export type UpdateSlackIntegrationRequest = components['schemas']['UpdateSlackIntegrationRequest'];
export type SlackInstallUrlResponse = components['schemas']['SlackInstallUrlResponse'];
export type SlackTestResponse = components['schemas']['SlackTestResponse'];

// Flag rules types
export type MatchCondition = components['schemas']['MatchCondition'];
export type MatchConditions = components['schemas']['MatchConditions'];
export type MatchSegment = components['schemas']['MatchSegment'];
export type RuleCondition = components['schemas']['RuleCondition'];
export type MatchRule = components['schemas']['MatchRule'];
export type MatchType = components['schemas']['MatchType'];
export type Variant = components['schemas']['Variant'];
export type Variants = components['schemas']['Variants'];
export type FlagRules = components['schemas']['FlagRules'];
export type FlagEnabledStatus = components['schemas']['FlagEnabledStatus'];

// Flag versioning types
export type FlagRulesVersion = components['schemas']['FlagRulesVersion'];
export type DeletedFeatureFlag = components['schemas']['DeletedFeatureFlag'];
export type PaginatedDeletedFlagsResponse = components['schemas']['PaginatedDeletedFlagsResponse'];
export type PaginatedVersionsResponse = components['schemas']['PaginatedVersionsResponse'];

// API key types
export type ApiKeyInfo = components['schemas']['ApiKeyInfo'];
export type ApiKeyStatusResponse = components['schemas']['ApiKeyStatusResponse'];
export type RotateApiKeyRequest = components['schemas']['RotateApiKeyRequest'];
export type RotateApiKeyResponse = components['schemas']['RotateApiKeyResponse'];
export type AbortRotationResponse = components['schemas']['AbortRotationResponse'];
export type RotationStatus = components['schemas']['RotationStatus'];


// User permissions types
export type UserPermission = components['schemas']['UserPermission'];
export type UserPermissionsResponse = components['schemas']['UserPermissionsResponse'];

// User profile and preferences types (manually defined until OpenAPI regenerated)
export interface UpdateProfileRequest {
  firstName: string;
  lastName: string;
}

export interface UserPreferencesResponse {
  theme: 'light' | 'dark';
}

export interface UpdatePreferencesRequest {
  theme: 'light' | 'dark';
}

// Account deletion types (manually defined until OpenAPI regenerated)
export interface OrgSummary {
  id: number;
  name: string;
}

export interface DeletionPreviewResponse {
  organizationsToDelete: OrgSummary[];
  organizationsRequiringNewAdmin: OrgSummary[];
  groupMemberships: number;
  canDelete: boolean;
}

export interface DeleteAccountRequest {
  password?: string;
  email?: string;
}

// Error response
export type ErrorResponse = components['schemas']['ErrorResponse'];

// =============================================================================
// Frontend-only types (not from API)
// =============================================================================

export type AuthMethod = 'password' | 'oidc';
export type PermissionScope = 'organization' | 'project' | 'environment';

export interface PermissionBundle {
  key: string;
  displayName: string;
  description: string;
  scope: PermissionScope;
}

// Legacy type alias for backwards compatibility
export interface OrgMember {
  userId: Id;
  email: string;
  firstName: string;
  lastName: string;
  roleId: Id;
  roleName: string;
}

// Audit types - defined manually due to OpenAPI generation issues with enums
export type AuditAction = 'Create' | 'Update' | 'Delete';
export type AuditEntityType = 'Organization' | 'Project' | 'Environment' | 'Flag' | 'FlagRules' | 'Segment' | 'ApiKey';

export interface AuditUser {
  firstName: string;
  lastName: string;
  email: string;
}

export interface AuditEntry {
  id: Id;
  timestamp: string;
  user?: AuditUser;
  action: AuditAction;
  entityType: AuditEntityType;
  entityId: Id;
  beforeValue?: string;
  afterValue?: string;
}

// SDK Telemetry types
export type TelemetryRecord = components['schemas']['TelemetryRecord'];
export type TelemetrySummary = components['schemas']['TelemetrySummary'];
export type ProjectTelemetry = components['schemas']['ProjectTelemetry'];

// System Admin types
export type SystemStatsResponse = components['schemas']['SystemStatsResponse'];
export type SystemUserResponse = components['schemas']['SystemUserResponse'];
export type PasswordResetLinkResponse = components['schemas']['PasswordResetLinkResponse'];
export type SystemOrganizationResponse = components['schemas']['SystemOrganizationResponse'];
export type SystemConnectionResponse = components['schemas']['SystemConnectionResponse'];
export type PaginatedUsersResponse = components['schemas']['PaginatedUsersResponse'];
export type PaginatedOrganizationsResponse = components['schemas']['PaginatedOrganizationsResponse'];
export type PaginatedConnectionsResponse = components['schemas']['PaginatedConnectionsResponse'];

// Organization usage and telemetry types
export type MonthlyUsageDetail = components['schemas']['MonthlyUsageDetail'];
export type OrgUsageResponse = components['schemas']['OrgUsageResponse'];
export type SdkSummary = components['schemas']['SdkSummary'];
export type PlatformSummary = components['schemas']['PlatformSummary'];
export type OrgTelemetryResponse = components['schemas']['OrgTelemetryResponse'];

// Organization analytics types
export type OrgAnalyticsDashboardResponse = components['schemas']['OrgAnalyticsDashboardResponse'];
export type OrgStatsResponse = components['schemas']['OrgStatsResponse'];

// System dashboard types
export type DailyRequestCount = components['schemas']['DailyRequestCount'];
export type UsageTrendsSection = components['schemas']['UsageTrendsSection'];
export type GrowthMetricsSection = components['schemas']['GrowthMetricsSection'];
export type OrgRequestCount = components['schemas']['OrgRequestCount'];
export type ProjectRequestCount = components['schemas']['ProjectRequestCount'];
export type TopListsSection = components['schemas']['TopListsSection'];
export type SdkDistributionEntry = components['schemas']['SdkDistributionEntry'];
export type SdkInsightsSection = components['schemas']['SdkInsightsSection'];
export type SystemDashboardResponse = components['schemas']['SystemDashboardResponse'];

export type VersionResponse = components['schemas']['VersionResponse'];

// Pagination params
export interface PaginationParams {
  limit?: number;
  offset?: number;
}
