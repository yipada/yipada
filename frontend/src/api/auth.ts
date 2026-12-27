import { get, post, put, del, setAccessToken, clearAccessToken } from './client';
import type {
  LoginRequest,
  SessionTokenResponse,
  UserInfoResponse,
  SetupStatusResponse,
  SetupRequest,
  SetupResponse,
  InvitationDetails,
  AcceptInvitationRequest,
  AcceptInvitationResponse,
  UserPermissionsResponse,
  UpdateProfileRequest,
  UserPreferencesResponse,
  UpdatePreferencesRequest,
  PasswordResetInfoResponse,
  SetPasswordRequest,
  SetPasswordResponse,
  ChangePasswordRequest,
  EmailConfirmationInfoResponse,
  ConfirmEmailResponse,
  DeletionPreviewResponse,
  DeleteAccountRequest,
} from './types';

export async function login(request: LoginRequest): Promise<SessionTokenResponse> {
  const response = await post<SessionTokenResponse>('/auth/login', request, false);
  setAccessToken(response.accessToken, response.expiresIn);
  return response;
}

export async function getMe(): Promise<UserInfoResponse> {
  return get<UserInfoResponse>('/auth/me');
}

export async function logout(): Promise<void> {
  await post<void>('/auth/logout');
}

export async function getSetupStatus(): Promise<SetupStatusResponse> {
  return get<SetupStatusResponse>('/setup/status', false);
}

export async function setup(request: SetupRequest): Promise<SetupResponse> {
  return post<SetupResponse>('/setup', request, false);
}

// Public invitation endpoints
export async function getInvitationByToken(token: string): Promise<InvitationDetails> {
  return get<InvitationDetails>(`/invitations/${token}`, false);
}

export async function acceptInvitation(token: string, request: AcceptInvitationRequest): Promise<AcceptInvitationResponse> {
  return post<AcceptInvitationResponse>(`/invitations/${token}/accept`, request, false);
}

// Authenticated invitation acceptance (for logged-in users)
export async function acceptInvitationAuthenticated(
  token: string
): Promise<AcceptInvitationResponse> {
  return post<AcceptInvitationResponse>(`/invitations/${token}/join`, {});
}

// Get current user's permissions for a specific organization
export async function getMyPermissions(orgId: number): Promise<UserPermissionsResponse> {
  return get<UserPermissionsResponse>(`/orgs/${orgId}/permissions/me`);
}

// Update current user's profile (name)
export async function updateProfile(request: UpdateProfileRequest): Promise<UserInfoResponse> {
  return put<UserInfoResponse>('/auth/me', request);
}

// Set a password on an OAuth-only account, or change an existing password
export async function changePassword(request: ChangePasswordRequest): Promise<void> {
  await put<void>('/auth/me/password', request);
  // The server ended all sessions and set a new refresh cookie, so get a new access token on the next request
  clearAccessToken();
}

// Get current user's preferences
export async function getPreferences(): Promise<UserPreferencesResponse> {
  return get<UserPreferencesResponse>('/auth/preferences');
}

// Update current user's preferences
export async function updatePreferences(request: UpdatePreferencesRequest): Promise<UserPreferencesResponse> {
  return put<UserPreferencesResponse>('/auth/preferences', request);
}

// Public password reset endpoints
export async function requestPasswordReset(email: string): Promise<void> {
  return post<void>('/password-reset/request', { email }, false);
}

export async function getPasswordResetInfo(token: string): Promise<PasswordResetInfoResponse> {
  return get<PasswordResetInfoResponse>(`/password-reset/${token}`, false);
}

export async function setPassword(token: string, request: SetPasswordRequest): Promise<SetPasswordResponse> {
  return post<SetPasswordResponse>(`/password-reset/${token}`, request, false);
}

// Email confirmation endpoints
export async function requestEmailConfirmation(): Promise<void> {
  await post<void>('/email-confirmation');
}

export async function getEmailConfirmationInfo(token: string): Promise<EmailConfirmationInfoResponse> {
  return get<EmailConfirmationInfoResponse>(`/email-confirmation/${token}`, false);
}

export async function confirmEmail(token: string): Promise<ConfirmEmailResponse> {
  return post<ConfirmEmailResponse>(`/email-confirmation/${token}`, {}, false);
}

// Account deletion endpoints
export async function getDeletionPreview(): Promise<DeletionPreviewResponse> {
  return get<DeletionPreviewResponse>('/auth/me/deletion-preview');
}

export async function deleteAccount(request: DeleteAccountRequest): Promise<void> {
  return del('/auth/me', true, request);
}

// Device authorization endpoints (CLI login flow)
export interface DeviceVerifyResponse {
  success: boolean;
  message: string;
}

export interface DeviceAuthorizeRequest {
  userCode: string;
}

export interface DeviceAuthorizeResponse {
  success: boolean;
  message: string;
}

export async function verifyDeviceCode(userCode: string): Promise<DeviceVerifyResponse> {
  return get<DeviceVerifyResponse>(`/auth/device/verify?user_code=${encodeURIComponent(userCode)}`, false);
}

export async function authorizeDevice(request: DeviceAuthorizeRequest): Promise<DeviceAuthorizeResponse> {
  return post<DeviceAuthorizeResponse>('/auth/device/authorize', request);
}

// Log out from all devices
export async function logoutEverywhere(): Promise<void> {
  await post<void>('/auth/logout-everywhere');
}
