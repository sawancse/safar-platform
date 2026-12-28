import { API_BASE_URL } from '@/lib/config';
import * as SecureStore from 'expo-secure-store';

const BASE_URL: string = API_BASE_URL;

async function apiFetch<T>(path: string, options: RequestInit = {}): Promise<T> {
  let res: Response;
  try {
    res = await fetch(`${BASE_URL}${path}`, {
      ...options,
      headers: {
        'Content-Type': 'application/json',
        ...(options.headers ?? {}),
      },
    });
  } catch (e: any) {
    // Name the host so a blocked/unreachable API is visible instead of looking like "no results".
    throw new Error(`Cannot reach ${BASE_URL} (${e?.message ?? 'network error'})`);
  }
  if (!res.ok) {
    let msg = `HTTP ${res.status}`;
    try {
      const body = await res.json();
      // Spring problem-detail bodies carry the reason in `detail`; older handlers use `message`/`error`.
      msg = body.detail ?? body.message ?? body.error ?? body.title ?? msg;
    } catch {}
    throw new Error(msg);
  }
  return res.json() as Promise<T>;
}

export const api = {
  search(params: Record<string, string>) {
    const qs = new URLSearchParams(params).toString();
    return apiFetch<{ listings: any[]; totalHits: number; page: number; size: number }>(`/api/v1/search/listings?${qs}`);
  },

  autocomplete(q: string) {
    return apiFetch<string[]>(`/api/v1/search/autocomplete?q=${encodeURIComponent(q)}`);
  },

  getListing(id: string) {
    return apiFetch<any>(`/api/v1/listings/${id}`);
  },

  sendOtp(phone: string) {
    return apiFetch<void>('/api/v1/auth/otp/send', {
      method: 'POST',
      body: JSON.stringify({ phone }),
    });
  },

  verifyOtp(phone: string, otp: string, name?: string, email?: string) {
    return apiFetch<{ accessToken: string; refreshToken: string; userId: string; role: string }>(
      '/api/v1/auth/otp/verify',
      {
        method: 'POST',
        body: JSON.stringify({ phone, otp, name, email }),
      }
    );
  },

  googleSignIn(idToken: string) {
    return apiFetch<any>('/api/v1/auth/google/signin', {
      method: 'POST',
      body: JSON.stringify({ idToken }),
    });
  },

  /* ── Email OTP ─────────────────────────────────────────── */
  sendEmailOtp(email: string) {
    return apiFetch<void>('/api/v1/auth/otp/email/send', {
      method: 'POST',
      body: JSON.stringify({ email }),
    });
  },

  verifyEmailOtp(email: string, otp: string, name?: string) {
    return apiFetch<{ accessToken: string; refreshToken: string; userId: string; role: string }>(
      '/api/v1/auth/otp/email/verify',
      {
        method: 'POST',
        body: JSON.stringify({ email, otp, name }),
      }
    );
  },

  /* ── Password Auth ─────────────────────────────────────── */
  checkAuthMethod(email: string) {
    return apiFetch<{ exists: boolean; hasPassword: boolean; methods: string[] }>(
      `/api/v1/auth/check-method?email=${encodeURIComponent(email)}`
    );
  },

  passwordSignIn(email: string, password: string) {
    return apiFetch<{ accessToken: string; refreshToken: string; userId: string; role: string }>(
      '/api/v1/auth/password/signin',
      {
        method: 'POST',
        body: JSON.stringify({ email, password }),
      }
    );
  },

  async setPassword(password: string, token: string) {
    const userId = await SecureStore.getItemAsync('safar_user_id');
    return apiFetch<{ status: string }>('/api/v1/auth/password/set', {
      method: 'POST',
      body: JSON.stringify({ password }),
      headers: { Authorization: `Bearer ${token}`, 'X-User-Id': userId || '' },
    });
  },

  async changePassword(oldPassword: string, newPassword: string, token: string) {
    const userId = await SecureStore.getItemAsync('safar_user_id');
    return apiFetch<{ status: string }>('/api/v1/auth/password/change', {
      method: 'POST',
      body: JSON.stringify({ oldPassword, newPassword }),
      headers: { Authorization: `Bearer ${token}`, 'X-User-Id': userId || '' },
    });
  },

  resetPassword(email: string, otp: string, newPassword: string) {
    return apiFetch<{ accessToken: string; refreshToken: string; userId: string; role: string }>(
      '/api/v1/auth/password/reset',
      {
        method: 'POST',
        body: JSON.stringify({ email, otp, newPassword }),
      }
    );
  },

  getMyBookings(token: string) {
    return apiFetch<any[]>('/api/v1/bookings/me', {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  createBooking(body: object, token: string) {
    return apiFetch<any>('/api/v1/bookings', {
      method: 'POST',
      headers: { Authorization: `Bearer ${token}` },
      body: JSON.stringify(body),
    });
  },

  createPaymentOrder(bookingId: string, token: string) {
    return apiFetch<any>('/api/v1/payments/orders', {
      method: 'POST',
      headers: { Authorization: `Bearer ${token}` },
      body: JSON.stringify({ bookingId }),
    });
  },

  cancelBooking(id: string, reason: string, token: string) {
    return apiFetch<any>(`/api/v1/bookings/${id}/cancel?reason=${encodeURIComponent(reason)}`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  /** Guest asks to pay cash on arrival; the host still has to confirm. */
  requestCashOnArrival(id: string, token: string) {
    return apiFetch<any>(`/api/v1/bookings/${id}/request-cash`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  confirmBooking(id: string, token: string) {
    return apiFetch<any>(`/api/v1/bookings/${id}/confirm`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  createReview(data: {
    bookingId: string; rating: number; comment?: string;
    ratingCleanliness?: number; ratingLocation?: number; ratingValue?: number;
    ratingCommunication?: number; ratingCheckIn?: number; ratingAccuracy?: number;
  }, token: string) {
    return apiFetch<any>('/api/v1/reviews', {
      method: 'POST',
      body: JSON.stringify(data),
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  getListingReviews(listingId: string) {
    return apiFetch<any[]>(`/api/v1/reviews/listing/${listingId}`);
  },

  getListingReviewStats(listingId: string) {
    return apiFetch<any>(`/api/v1/reviews/listing/${listingId}/stats`);
  },

  getMyReviews(token: string) {
    return apiFetch<any[]>('/api/v1/reviews/me', {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  getMyListings(token: string) {
    return apiFetch<any[]>('/api/v1/listings/mine', {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  /* ── Miles ────────────────────────────────────────────────── */
  getMilesBalance(token: string) {
    return apiFetch<any>('/api/v1/miles/balance', {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  getMilesHistory(token: string, page = 0) {
    return apiFetch<any>(`/api/v1/miles/history?page=${page}&size=20`, {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  redeemMiles(bookingId: string, miles: number, token: string) {
    return apiFetch<void>('/api/v1/miles/redeem', {
      method: 'POST',
      body: JSON.stringify({ bookingId, miles }),
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  /* ── Experiences ──────────────────────────────────────────── */
  getExperiences(params?: { city?: string; category?: string }) {
    const qs = new URLSearchParams();
    if (params?.city) qs.set('city', params.city);
    if (params?.category) qs.set('category', params.category);
    const query = qs.toString();
    return apiFetch<any[]>(`/api/v1/experiences${query ? `?${query}` : ''}`);
  },

  getExperience(id: string) {
    return apiFetch<any>(`/api/v1/experiences/${id}`);
  },

  bookExperience(data: { sessionId: string; numGuests: number }) {
    return apiFetch('/api/v1/experience-bookings', { method: 'POST', body: JSON.stringify(data) });
  },

  getMyExperienceBookings() {
    return apiFetch<any[]>('/api/v1/experience-bookings');
  },

  getHostExperiences() {
    return apiFetch<any[]>('/api/v1/experiences/host');
  },

  /* ── Medical Tourism ──────────────────────────────────────── */
  getMedicalStaySearch(params?: { city?: string; specialty?: string }) {
    const qs = new URLSearchParams();
    if (params?.city) qs.set('city', params.city);
    if (params?.specialty) qs.set('specialty', params.specialty);
    const query = qs.toString();
    return apiFetch<any[]>(`/api/v1/medical-stay/search${query ? `?${query}` : ''}`);
  },

  getHospitals() {
    return apiFetch<any[]>('/api/v1/medical-stay/hospitals');
  },

  /* ── Nomad Network ────────────────────────────────────────── */
  getNomadFeed(city: string, category?: string) {
    const qs = new URLSearchParams({ city });
    if (category) qs.set('category', category);
    return apiFetch<any[]>(`/api/v1/nomad/feed?${qs}`);
  },

  createNomadPost(data: { title: string; body: string; category: string; city: string }, token: string) {
    return apiFetch<any>('/api/v1/nomad/posts', {
      method: 'POST',
      body: JSON.stringify(data),
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  addComment(postId: string, body: string, token: string) {
    return apiFetch<any>(`/api/v1/nomad/posts/${postId}/comments`, {
      method: 'POST',
      body: JSON.stringify({ body }),
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  /* ── Host Bookings ─────────────────────────────────────── */
  getHostBookings(token: string) {
    return apiFetch<any[]>('/api/v1/bookings/host', {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  checkInBooking(id: string, token: string) {
    return apiFetch<any>(`/api/v1/bookings/${id}/check-in`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  completeBooking(id: string, token: string) {
    return apiFetch<any>(`/api/v1/bookings/${id}/complete`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  markNoShow(id: string, token: string) {
    return apiFetch<any>(`/api/v1/bookings/${id}/no-show`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  /* ── User Profile ────────────────────────────────────────── */
  getMyProfile(token: string) {
    return apiFetch<any>('/api/v1/users/me', {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  updateMyProfile(data: object, token: string) {
    return apiFetch<any>('/api/v1/users/me', {
      method: 'PUT',
      body: JSON.stringify(data),
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  /* ── Co-travelers ────────────────────────────────────────── */
  getCoTravelers(token: string) {
    return apiFetch<any[]>('/api/v1/users/me/co-travelers', {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  addCoTraveler(data: { firstName: string; lastName: string; dateOfBirth?: string; gender?: string }, token: string) {
    return apiFetch<any>('/api/v1/users/me/co-travelers', {
      method: 'POST',
      body: JSON.stringify(data),
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  removeCoTraveler(id: string, token: string) {
    return apiFetch<void>(`/api/v1/users/me/co-travelers/${id}`, {
      method: 'DELETE',
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  /* ── Host Subscription ──────────────────────────────────── */
  getMySubscription(token: string) {
    return apiFetch<any>('/api/v1/users/me/subscription', {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  startSubscriptionTrial(tier: string, token: string) {
    return apiFetch<any>(`/api/v1/users/me/subscription/trial?tier=${tier}`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  upgradeSubscription(tier: string, token: string) {
    return apiFetch<any>(`/api/v1/users/me/subscription/upgrade?tier=${tier}`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  /* ── Avatar ──────────────────────────────────────────────── */
  async uploadAvatar(uri: string, token: string): Promise<{ avatarUrl: string }> {
    const filename = uri.split('/').pop() ?? 'avatar.jpg';
    const match = /\.(\w+)$/.exec(filename);
    const type = match ? `image/${match[1]}` : 'image/jpeg';

    const formData = new FormData();
    formData.append('file', { uri, name: filename, type } as any);

    const res = await fetch(`${BASE_URL}/api/v1/users/me/avatar`, {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${token}`,
        'Content-Type': 'multipart/form-data',
      },
      body: formData,
    });
    if (!res.ok) {
      let msg = `HTTP ${res.status}`;
      try { const b = await res.json(); msg = b.detail ?? b.message ?? b.error ?? b.title ?? msg; } catch {}
      throw new Error(msg);
    }
    return res.json() as Promise<{ avatarUrl: string }>;
  },

  /* ── Messaging ──────────────────────────────────────────── */
  sendMessage(data: { listingId: string; recipientId: string; bookingId?: string; content: string }, token: string) {
    return apiFetch<any>('/api/v1/messages', {
      method: 'POST',
      body: JSON.stringify(data),
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  getConversations(token: string) {
    return apiFetch<any[]>('/api/v1/messages/conversations', {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  getMessages(conversationId: string, token: string, page = 0) {
    return apiFetch<any>(`/api/v1/messages/conversations/${conversationId}?page=${page}&size=50`, {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  markAsRead(conversationId: string, token: string) {
    return apiFetch<void>(`/api/v1/messages/conversations/${conversationId}/read`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  getUnreadCount(token: string) {
    return apiFetch<any>('/api/v1/messages/unread-count', {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  /* ── Notifications ────────────────────────────────────────── */
  getNotifications(token: string, page = 0, size = 20) {
    return apiFetch<{ content: any[]; totalElements: number }>(
      `/api/v1/notifications?page=${page}&size=${size}`,
      { headers: { Authorization: `Bearer ${token}` } }
    );
  },

  getUnreadNotificationCount(token: string) {
    return apiFetch<{ count: number }>('/api/v1/notifications/unread-count', {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  markNotificationRead(id: string, token: string) {
    return apiFetch<void>(`/api/v1/notifications/${id}/read`, {
      method: 'PATCH',
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  markAllNotificationsRead(token: string) {
    return apiFetch<void>('/api/v1/notifications/read-all', {
      method: 'POST',
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  /* ── Bucket List ──────────────────────────────────────────── */
  getBucketList(token: string) {
    return apiFetch<any[]>('/api/v1/bucket-list', {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  addToBucketList(listingId: string, token: string) {
    return apiFetch<any>(`/api/v1/bucket-list/${listingId}`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  removeFromBucketList(listingId: string, token: string) {
    return apiFetch<void>(`/api/v1/bucket-list/${listingId}`, {
      method: 'DELETE',
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  /* ── Listing CRUD ────────────────────────────────────────── */
  createListing(data: object, token: string) {
    return apiFetch<any>('/api/v1/listings', {
      method: 'POST',
      body: JSON.stringify(data),
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  updateListing(id: string, data: object, token: string) {
    return apiFetch<any>(`/api/v1/listings/${id}`, {
      method: 'PUT',
      body: JSON.stringify(data),
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  submitForVerification(id: string, token: string) {
    return apiFetch<any>(`/api/v1/listings/${id}/submit`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  archiveListing(id: string, token: string) {
    return apiFetch<any>(`/api/v1/listings/${id}/archive`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  restoreListing(id: string, token: string) {
    return apiFetch<any>(`/api/v1/listings/${id}/restore`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  pauseListing(id: string, token: string) {
    return apiFetch<any>(`/api/v1/listings/${id}/pause`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  unpauseListing(id: string, token: string) {
    return apiFetch<any>(`/api/v1/listings/${id}/unpause`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  toggleAashray(id: string, enabled: boolean, token: string) {
    return apiFetch<any>(`/api/v1/listings/${id}/aashray?enabled=${enabled}`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  /* ── Room Types ──────────────────────────────────────────── */
  getRoomTypes(listingId: string, token: string) {
    return apiFetch<any[]>(`/api/v1/listings/${listingId}/room-types`, {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  createRoomType(listingId: string, data: object, token: string) {
    return apiFetch<any>(`/api/v1/listings/${listingId}/room-types`, {
      method: 'POST',
      body: JSON.stringify(data),
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  updateRoomType(listingId: string, roomTypeId: string, data: object, token: string) {
    return apiFetch<any>(`/api/v1/listings/${listingId}/room-types/${roomTypeId}`, {
      method: 'PUT',
      body: JSON.stringify(data),
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  deleteRoomType(listingId: string, roomTypeId: string, token: string) {
    return apiFetch<void>(`/api/v1/listings/${listingId}/room-types/${roomTypeId}`, {
      method: 'DELETE',
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  /* ── Room Inclusions ─────────────────────────────────────── */
  getRoomTypeInclusions(listingId: string, roomTypeId: string, token: string) {
    return apiFetch<any[]>(`/api/v1/listings/${listingId}/room-types/${roomTypeId}/inclusions`, {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  createRoomTypeInclusion(listingId: string, roomTypeId: string, data: object, token: string) {
    return apiFetch<any>(`/api/v1/listings/${listingId}/room-types/${roomTypeId}/inclusions`, {
      method: 'POST',
      body: JSON.stringify(data),
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  deleteRoomTypeInclusion(listingId: string, roomTypeId: string, inclusionId: string, token: string) {
    return apiFetch<void>(`/api/v1/listings/${listingId}/room-types/${roomTypeId}/inclusions/${inclusionId}`, {
      method: 'DELETE',
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  /* ── Calendar & Availability ─────────────────────────────── */
  getAvailabilityMonth(listingId: string, year: number, month: number, token: string) {
    return apiFetch<any[]>(`/api/v1/listings/${listingId}/availability?year=${year}&month=${month}`, {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  bulkUpdateAvailability(listingId: string, data: object, token: string) {
    return apiFetch<any>(`/api/v1/listings/${listingId}/availability/bulk`, {
      method: 'PUT',
      body: JSON.stringify(data),
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  /* ── KYC ─────────────────────────────────────────────────── */
  getKyc(token: string) {
    return apiFetch<any>('/api/v1/users/me/kyc', {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  updateKycIdentity(data: object, token: string) {
    return apiFetch<any>('/api/v1/users/me/kyc/identity', {
      method: 'PUT',
      body: JSON.stringify(data),
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  updateKycAddress(data: object, token: string) {
    return apiFetch<any>('/api/v1/users/me/kyc/address', {
      method: 'PUT',
      body: JSON.stringify(data),
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  updateKycBank(data: object, token: string) {
    return apiFetch<any>('/api/v1/users/me/kyc/bank', {
      method: 'PUT',
      body: JSON.stringify(data),
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  updateKycBusiness(data: object, token: string) {
    return apiFetch<any>('/api/v1/users/me/kyc/business', {
      method: 'PUT',
      body: JSON.stringify(data),
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  submitKyc(token: string) {
    return apiFetch<any>('/api/v1/users/me/kyc/submit', {
      method: 'POST',
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  /* ── Host Earnings & Reports ─────────────────────────────── */
  getHostEarnings(token: string, params?: { from?: string; to?: string }) {
    const qs = new URLSearchParams();
    if (params?.from) qs.set('from', params.from);
    if (params?.to) qs.set('to', params.to);
    const query = qs.toString();
    return apiFetch<any>(`/api/v1/bookings/host/earnings${query ? `?${query}` : ''}`, {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  getGstInvoices(token: string, page = 0) {
    return apiFetch<any>(`/api/v1/payments/host/gst-invoices?page=${page}&size=20`, {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  getTdsReport(token: string, financialYear?: string) {
    const qs = financialYear ? `?financialYear=${financialYear}` : '';
    return apiFetch<any>(`/api/v1/payments/host/tds-report${qs}`, {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  getPnl(token: string, params?: { from?: string; to?: string }) {
    const qs = new URLSearchParams();
    if (params?.from) qs.set('from', params.from);
    if (params?.to) qs.set('to', params.to);
    const query = qs.toString();
    return apiFetch<any>(`/api/v1/payments/host/pnl${query ? `?${query}` : ''}`, {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  getHostTransactions(token: string, page = 0) {
    return apiFetch<any>(`/api/v1/payments/host/transactions?page=${page}&size=20`, {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  getOccupancyReport(token: string, listingId?: string) {
    const qs = listingId ? `?listingId=${listingId}` : '';
    return apiFetch<any>(`/api/v1/bookings/host/occupancy${qs}`, {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  /* ── Host Reviews ────────────────────────────────────────── */
  getHostReviews(token: string, params?: { listingId?: string; page?: number }) {
    const qs = new URLSearchParams();
    if (params?.listingId) qs.set('listingId', params.listingId);
    if (params?.page !== undefined) qs.set('page', String(params.page));
    qs.set('size', '20');
    const query = qs.toString();
    return apiFetch<any>(`/api/v1/reviews/host${query ? `?${query}` : ''}`, {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  getHostReviewStats(token: string) {
    return apiFetch<any>('/api/v1/reviews/host/stats', {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  addHostReply(reviewId: string, reply: string, token: string) {
    return apiFetch<any>(`/api/v1/reviews/${reviewId}/reply`, {
      method: 'POST',
      body: JSON.stringify({ reply }),
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  deleteHostReply(reviewId: string, token: string) {
    return apiFetch<void>(`/api/v1/reviews/${reviewId}/reply`, {
      method: 'DELETE',
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  /* ── Pricing Rules ───────────────────────────────────────── */
  getPricingRules(listingId: string, token: string) {
    return apiFetch<any[]>(`/api/v1/listings/${listingId}/pricing-rules`, {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  createPricingRule(listingId: string, data: object, token: string) {
    return apiFetch<any>(`/api/v1/listings/${listingId}/pricing-rules`, {
      method: 'POST',
      body: JSON.stringify(data),
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  deletePricingRule(listingId: string, ruleId: string, token: string) {
    return apiFetch<void>(`/api/v1/listings/${listingId}/pricing-rules/${ruleId}`, {
      method: 'DELETE',
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  /* ── PG Packages ─────────────────────────────────────────── */
  getPgPackages(listingId: string, token: string) {
    return apiFetch<any[]>(`/api/v1/listings/${listingId}/pg-packages`, {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  createPgPackage(listingId: string, data: object, token: string) {
    return apiFetch<any>(`/api/v1/listings/${listingId}/pg-packages`, {
      method: 'POST',
      body: JSON.stringify(data),
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  updatePgPackage(listingId: string, packageId: string, data: object, token: string) {
    return apiFetch<any>(`/api/v1/listings/${listingId}/pg-packages/${packageId}`, {
      method: 'PUT',
      body: JSON.stringify(data),
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  deletePgPackage(listingId: string, packageId: string, token: string) {
    return apiFetch<void>(`/api/v1/listings/${listingId}/pg-packages/${packageId}`, {
      method: 'DELETE',
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  /* ── iCal Feeds ──────────────────────────────────────────── */
  getICalFeeds(listingId: string, token: string) {
    return apiFetch<any[]>(`/api/v1/listings/${listingId}/ical-feeds`, {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  addICalFeed(listingId: string, data: { name: string; url: string }, token: string) {
    return apiFetch<any>(`/api/v1/listings/${listingId}/ical-feeds`, {
      method: 'POST',
      body: JSON.stringify(data),
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  syncICalFeed(listingId: string, feedId: string, token: string) {
    return apiFetch<any>(`/api/v1/listings/${listingId}/ical-feeds/${feedId}/sync`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  deleteICalFeed(listingId: string, feedId: string, token: string) {
    return apiFetch<void>(`/api/v1/listings/${listingId}/ical-feeds/${feedId}`, {
      method: 'DELETE',
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  exportICal(listingId: string, token: string) {
    return apiFetch<{ url: string }>(`/api/v1/listings/${listingId}/ical-export`, {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  /* ── AI Pricing ──────────────────────────────────────────── */
  aiPricingSuggest(listingId: string, date: string, token: string) {
    return apiFetch<any>(`/api/v1/ai/pricing/suggest?listingId=${listingId}&date=${date}`, {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  aiPricingCalendar(listingId: string, month: string, token: string) {
    return apiFetch<any>(`/api/v1/ai/pricing/calendar?listingId=${listingId}&month=${month}`, {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  aiPricingAnalytics(listingId: string, token: string) {
    return apiFetch<any>(`/api/v1/ai/pricing/analytics?listingId=${listingId}`, {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  /* ── Quick Replies ───────────────────────────────────────── */
  getQuickReplies(token: string) {
    return apiFetch<any[]>('/api/v1/messages/quick-replies', {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  createQuickReply(data: { label: string; text: string }, token: string) {
    return apiFetch<any>('/api/v1/messages/quick-replies', {
      method: 'POST',
      body: JSON.stringify(data),
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  deleteQuickReply(id: string, token: string) {
    return apiFetch<void>(`/api/v1/messages/quick-replies/${id}`, {
      method: 'DELETE',
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  /* ── Media Management ────────────────────────────────────── */
  getListingMedia(listingId: string) {
    return apiFetch<any[]>(`/api/v1/media/listing/${listingId}`);
  },

  async uploadListingPhoto(listingId: string, uri: string, category: string, token: string): Promise<any> {
    const filename = uri.split('/').pop() ?? 'photo.jpg';
    const match = /\.(\w+)$/.exec(filename);
    const type = match ? `image/${match[1]}` : 'image/jpeg';
    const formData = new FormData();
    formData.append('file', { uri, name: filename, type } as any);
    formData.append('mediaType', 'PHOTO');
    if (category) formData.append('category', category);
    // listing-service owns multipart listing photos. The old target
    // POST /api/v1/media/upload does not exist on media-service (401/404).
    const res = await fetch(`${BASE_URL}/api/v1/listings/${listingId}/media/upload`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${token}` },
      body: formData,
    });
    if (!res.ok) {
      let msg = `HTTP ${res.status}`;
      try { const b = await res.json(); msg = b.detail ?? b.message ?? b.error ?? b.title ?? msg; } catch {}
      throw new Error(msg);
    }
    return res.json();
  },

  deleteMedia(listingId: string, mediaId: string, token: string) {
    return apiFetch<void>(`/api/v1/listings/${listingId}/media/${mediaId}`, {
      method: 'DELETE',
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  reorderMedia(listingId: string, mediaIds: string[], token: string) {
    return apiFetch<void>(`/api/v1/media/listing/${listingId}/reorder`, {
      method: 'PUT',
      body: JSON.stringify({ mediaIds }),
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  /* ── Booking Guests ──────────────────────────────────────── */
  getBookingGuests(bookingId: string, token: string) {
    return apiFetch<any[]>(`/api/v1/bookings/${bookingId}/guests`, {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  addBookingGuest(bookingId: string, data: object, token: string) {
    return apiFetch<any>(`/api/v1/bookings/${bookingId}/guests`, {
      method: 'POST',
      body: JSON.stringify(data),
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  removeBookingGuest(bookingId: string, guestId: string, token: string) {
    return apiFetch<void>(`/api/v1/bookings/${bookingId}/guests/${guestId}`, {
      method: 'DELETE',
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  /* ── Payment Methods ─────────────────────────────────────── */
  getPaymentMethods(token: string) {
    return apiFetch<any[]>('/api/v1/payments/methods', {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  createPaymentMethod(data: object, token: string) {
    return apiFetch<any>('/api/v1/payments/methods', {
      method: 'POST',
      body: JSON.stringify(data),
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  deletePaymentMethod(id: string, token: string) {
    return apiFetch<void>(`/api/v1/payments/methods/${id}`, {
      method: 'DELETE',
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  setDefaultPaymentMethod(id: string, token: string) {
    return apiFetch<any>(`/api/v1/payments/methods/${id}/default`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  getCommissionRate(token: string) {
    return apiFetch<any>('/api/v1/payments/commission-rate', {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  /* ── PG Tenancy ──────────────────────────────────────────── */
  getTenants(listingId: string, token: string) {
    return apiFetch<any[]>(`/api/v1/listings/${listingId}/tenants`, {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  addTenant(listingId: string, data: object, token: string) {
    return apiFetch<any>(`/api/v1/listings/${listingId}/tenants`, {
      method: 'POST',
      body: JSON.stringify(data),
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  updateTenant(listingId: string, tenantId: string, data: object, token: string) {
    return apiFetch<any>(`/api/v1/listings/${listingId}/tenants/${tenantId}`, {
      method: 'PUT',
      body: JSON.stringify(data),
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  removeTenant(listingId: string, tenantId: string, token: string) {
    return apiFetch<void>(`/api/v1/listings/${listingId}/tenants/${tenantId}`, {
      method: 'DELETE',
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  updatePenaltyConfig(tenancyId: string, gracePeriodDays: number, latePenaltyBps: number, maxPenaltyPercent: number, token: string) {
    return apiFetch<any>(
      `/api/v1/pg-tenancies/${tenancyId}/penalty-config?gracePeriodDays=${gracePeriodDays}&latePenaltyBps=${latePenaltyBps}&maxPenaltyPercent=${maxPenaltyPercent}`,
      { method: 'PATCH', headers: { Authorization: `Bearer ${token}` } }
    );
  },

  /* ── Reverse Search / Looking For ────────────────────────── */
  createLookingFor(data: object, token: string) {
    return apiFetch<any>('/api/v1/looking-for', {
      method: 'POST',
      body: JSON.stringify(data),
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  getMyLookingFor(token: string) {
    return apiFetch<any[]>('/api/v1/looking-for/me', {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  getLookingForMatches(id: string, token: string) {
    return apiFetch<any[]>(`/api/v1/looking-for/${id}/matches`, {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  /* ── Sign out all ────────────────────────────────────────── */
  logoutAll(token: string) {
    return apiFetch<void>('/api/v1/auth/logout-all', {
      method: 'POST',
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  /* ── Subscription Invoices ───────────────────────────────── */
  getSubscriptionInvoices(token: string) {
    return apiFetch<any[]>('/api/v1/users/me/subscription/invoices', {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  /* ── Host Expenses ───────────────────────────────────────── */
  getHostExpenses(token: string, params?: { from?: string; to?: string }) {
    const qs = new URLSearchParams();
    if (params?.from) qs.set('from', params.from);
    if (params?.to) qs.set('to', params.to);
    const query = qs.toString();
    return apiFetch<any[]>(`/api/v1/payments/host/expenses${query ? `?${query}` : ''}`, {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  /* ── Listing Available Room Types ────────────────────────── */
  getAvailableRoomTypes(listingId: string, checkIn: string, checkOut: string) {
    return apiFetch<any[]>(`/api/v1/listings/${listingId}/room-types/available?checkIn=${checkIn}&checkOut=${checkOut}`);
  },

  /* ── Host Profile (public) ───────────────────────────────── */
  getHostProfile(userId: string) {
    return apiFetch<any>(`/api/v1/users/${userId}/host-profile`);
  },

  /* ── PG Tenant Dashboard ──────────────────────────────────── */
  getTenantDashboard(token: string) {
    return apiFetch<any>('/api/v1/pg-tenancies/my-dashboard', {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  /* ── PG Agreement ─────────────────────────────────────────── */
  getAgreement(tenancyId: string, token: string) {
    return apiFetch<any>(`/api/v1/pg-tenancies/${tenancyId}/agreement`, {
      headers: { Authorization: `Bearer ${token}` },
    });
  },
  getAgreementText(tenancyId: string, token: string) {
    return apiFetch<string>(`/api/v1/pg-tenancies/${tenancyId}/agreement/text`, {
      headers: { Authorization: `Bearer ${token}` },
    });
  },
  tenantSignAgreement(tenancyId: string, token: string) {
    return apiFetch<any>(`/api/v1/pg-tenancies/${tenancyId}/agreement/tenant-sign`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  /* ── PG Settlement ────────────────────────────────────────── */
  getSettlement(tenancyId: string, token: string) {
    return apiFetch<any>(`/api/v1/pg-tenancies/${tenancyId}/settlement`, {
      headers: { Authorization: `Bearer ${token}` },
    });
  },
  approveSettlement(tenancyId: string, token: string) {
    return apiFetch<any>(`/api/v1/pg-tenancies/${tenancyId}/settlement/approve`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${token}`, 'X-User-Role': 'TENANT' },
    });
  },

  /* ── Utility Readings ─────────────────────────────────────── */
  getUtilityReadings(tenancyId: string, token: string, type?: string) {
    return apiFetch<any[]>(`/api/v1/pg-tenancies/${tenancyId}/utility-readings${type ? `?utilityType=${type}` : ''}`, {
      headers: { Authorization: `Bearer ${token}` },
    });
  },
  getUnbilledUtilities(tenancyId: string, token: string) {
    return apiFetch<any>(`/api/v1/pg-tenancies/${tenancyId}/utility-readings/unbilled`, {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  /* ── Maintenance Requests ─────────────────────────────────── */
  getMaintenanceRequests(tenancyId: string, token: string, status?: string) {
    return apiFetch<any>(`/api/v1/pg-tenancies/${tenancyId}/maintenance${status ? `?status=${status}` : ''}`, {
      headers: { Authorization: `Bearer ${token}` },
    });
  },
  createMaintenanceRequest(tenancyId: string, data: any, token: string) {
    return apiFetch<any>(`/api/v1/pg-tenancies/${tenancyId}/maintenance`, {
      method: 'POST',
      body: JSON.stringify(data),
      headers: { Authorization: `Bearer ${token}` },
    });
  },
  rateMaintenanceRequest(tenancyId: string, requestId: string, rating: number, feedback: string, token: string) {
    return apiFetch<any>(`/api/v1/pg-tenancies/${tenancyId}/maintenance/${requestId}/rate`, {
      method: 'POST',
      body: JSON.stringify({ rating, feedback }),
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  /* ── Tenancy Invoices ─────────────────────────────────────── */
  getTenancyInvoices(tenancyId: string, token: string) {
    return apiFetch<any>(`/api/v1/pg-tenancies/${tenancyId}/invoices`, {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  /* ── Host Payouts ─────────────────────────────────────────── */
  getHostPayouts(hostId: string, token: string) {
    return apiFetch<any>(`/api/v1/payments/host-payouts?hostId=${hostId}`, {
      headers: { Authorization: `Bearer ${token}` },
    });
  },
  getHostPayoutSummary(hostId: string, month: number, year: number, token: string) {
    return apiFetch<any>(`/api/v1/payments/host-payouts/summary?hostId=${hostId}&month=${month}&year=${year}`, {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  /* ── Buy/Sell Marketplace ──────────────────────────────────── */
  searchSaleProperties(params: Record<string, string>, token?: string) {
    const qs = new URLSearchParams(params).toString();
    return apiFetch<{ properties: any[]; totalHits: number; page: number; size: number }>(
      `/api/v1/sale-properties/search?${qs}`,
      token ? { headers: { Authorization: `Bearer ${token}` } } : {}
    );
  },

  getSaleProperty(id: string, token?: string) {
    return apiFetch<any>(
      `/api/v1/sale-properties/${id}`,
      token ? { headers: { Authorization: `Bearer ${token}` } } : {}
    );
  },

  createSaleProperty(data: object, token: string) {
    return apiFetch<any>('/api/v1/sale-properties', {
      method: 'POST',
      body: JSON.stringify(data),
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  getSellerSaleProperties(token: string) {
    return apiFetch<any[]>('/api/v1/sale-properties/mine', {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  updateSalePropertyStatus(id: string, status: string, token: string) {
    return apiFetch<any>(`/api/v1/sale-properties/${id}/status?status=${status}`, {
      method: 'PATCH',
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  createInquiry(data: { salePropertyId: string; message: string; phone?: string }, token: string) {
    return apiFetch<any>('/api/v1/sale-properties/inquiries', {
      method: 'POST',
      body: JSON.stringify(data),
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  getSellerInquiries(token: string) {
    return apiFetch<any[]>('/api/v1/sale-properties/inquiries/mine', {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  scheduleSiteVisit(data: { salePropertyId: string; preferredDate: string; preferredTime: string; note?: string }, token: string) {
    return apiFetch<any>('/api/v1/sale-properties/site-visits', {
      method: 'POST',
      body: JSON.stringify(data),
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  getSellerSiteVisits(token: string) {
    return apiFetch<any[]>('/api/v1/sale-properties/site-visits/mine', {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  updateSiteVisitStatus(visitId: string, status: string, token: string) {
    return apiFetch<any>(`/api/v1/sale-properties/site-visits/${visitId}/status?status=${status}`, {
      method: 'PATCH',
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  /* ── Sale Properties (Buy/Sell) ──────────────────────────── */
  searchSaleProperties(params: Record<string, any>, token?: string) {
    const qs = new URLSearchParams();
    Object.entries(params).forEach(([k, v]) => {
      if (v != null && v !== '') qs.set(k, String(v));
    });
    return apiFetch<any>(`/api/v1/search/sale-properties?${qs}`, token ? {
      headers: { Authorization: `Bearer ${token}` },
    } : undefined);
  },

  getSaleProperty(id: string, token?: string) {
    return apiFetch<any>(`/api/v1/sale-properties/${id}`, token ? {
      headers: { Authorization: `Bearer ${token}` },
    } : undefined);
  },

  createSaleProperty(data: object, token: string) {
    return apiFetch<any>('/api/v1/sale-properties', {
      method: 'POST',
      body: JSON.stringify(data),
      headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    });
  },

  getSellerSaleProperties(token: string) {
    return apiFetch<any>('/api/v1/sale-properties/seller', {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  updateSalePropertyStatus(id: string, status: string, token: string) {
    return apiFetch<any>(`/api/v1/sale-properties/${id}/status?status=${status}`, {
      method: 'PATCH',
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  getSimilarSaleProperties(id: string) {
    return apiFetch<any[]>(`/api/v1/sale-properties/${id}/similar`);
  },

  createInquiry(data: object, token: string) {
    return apiFetch<any>('/api/v1/inquiries', {
      method: 'POST',
      body: JSON.stringify(data),
      headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    });
  },

  getSellerInquiries(token: string) {
    return apiFetch<any>('/api/v1/inquiries/seller', {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  updateInquiryStatus(id: string, status: string, token: string) {
    return apiFetch<any>(`/api/v1/inquiries/${id}/status?status=${status}`, {
      method: 'PATCH',
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  scheduleSiteVisit(data: object, token: string) {
    return apiFetch<any>('/api/v1/site-visits', {
      method: 'POST',
      body: JSON.stringify(data),
      headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    });
  },

  getSellerSiteVisits(token: string) {
    return apiFetch<any>('/api/v1/site-visits/seller', {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  updateVisitStatus(id: string, status: string, token: string) {
    return apiFetch<any>(`/api/v1/site-visits/${id}/status?status=${status}`, {
      method: 'PATCH',
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  /* ── Referrals ───────────────────────────────────────────── */
  getMyReferralCode(token: string) {
    return apiFetch<{ code: string }>('/api/v1/referrals/my-code', {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  applyReferralCode(code: string, token: string) {
    return apiFetch<any>(`/api/v1/referrals/apply?code=${code}`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  getReferralStats(token: string) {
    return apiFetch<any>('/api/v1/referrals/stats', {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  getMyReferrals(token: string) {
    return apiFetch<any[]>('/api/v1/referrals/my-referrals', {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  /* ── Loyalty ─────────────────────────────────────────────── */
  getLoyaltyStatus(token: string) {
    return apiFetch<any>('/api/v1/loyalty/status', {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  getLoyaltyTransactions(token: string) {
    return apiFetch<any>('/api/v1/loyalty/transactions', {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  /* ── Builder Projects ────────────────────────────────────── */
  searchBuilderProjects(params: Record<string, any>) {
    const qs = new URLSearchParams();
    Object.entries(params).forEach(([k, v]) => { if (v != null && v !== '') qs.set(k, String(v)); });
    return apiFetch<any>(`/api/v1/search/builder-projects?${qs}`);
  },
  getBuilderProject(id: string) {
    return apiFetch<any>(`/api/v1/builder-projects/${id}`);
  },
  getUnitTypes(projectId: string) {
    return apiFetch<any[]>(`/api/v1/builder-projects/${projectId}/unit-types`);
  },
  calculateUnitPrice(unitTypeId: string, floor: number, preferredFacing: boolean) {
    return apiFetch<any>(`/api/v1/builder-projects/unit-types/${unitTypeId}/calculate-price?floor=${floor}&preferredFacing=${preferredFacing}`);
  },
  getConstructionUpdates(projectId: string) {
    return apiFetch<any[]>(`/api/v1/builder-projects/${projectId}/construction-updates`);
  },
  createBuilderProject(data: object, token: string) {
    return apiFetch<any>('/api/v1/builder-projects', {
      method: 'POST', body: JSON.stringify(data),
      headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    });
  },
  getMyBuilderProjects(token: string) {
    return apiFetch<any>('/api/v1/builder-projects/my-projects', {
      headers: { Authorization: `Bearer ${token}` },
    });
  },
  addUnitType(projectId: string, data: object, token: string) {
    return apiFetch<any>(`/api/v1/builder-projects/${projectId}/unit-types`, {
      method: 'POST', body: JSON.stringify(data),
      headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    });
  },
  publishBuilderProject(id: string, token: string) {
    return apiFetch<any>(`/api/v1/builder-projects/${id}/publish`, {
      method: 'POST', headers: { Authorization: `Bearer ${token}` },
    });
  },
  addConstructionUpdate(projectId: string, data: object, token: string) {
    return apiFetch<any>(`/api/v1/builder-projects/${projectId}/construction-updates`, {
      method: 'POST', body: JSON.stringify(data),
      headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    });
  },

  // ── BhramanKaro Cooks / Services marketplace ───────────────────────────────────
  searchChefs(params: Record<string, string>) {
    const qs = new URLSearchParams(params).toString();
    return apiFetch<any>(`/api/v1/chefs/search?${qs}`);
  },
  getChef(chefId: string) {
    return apiFetch<any>(`/api/v1/chefs/${chefId}`);
  },
  getChefMenus(chefId: string) {
    return apiFetch<any[]>(`/api/v1/chefs/${chefId}/menus`);
  },
  getMenuItems(menuId: string) {
    return apiFetch<any[]>(`/api/v1/chefs/menus/${menuId}/items`);
  },
  getChefReviews(chefId: string) {
    return apiFetch<any[]>(`/api/v1/chefs/${chefId}/reviews`);
  },
  getChefPhotos(chefId: string) {
    return apiFetch<any[]>(`/api/v1/chefs/${chefId}/photos`).catch(() => [] as any[]);
  },
  getChefCalendar(chefId: string, from: string, to: string) {
    return apiFetch<any>(`/api/v1/chefs/${chefId}/calendar?from=${from}&to=${to}`).catch(() => null);
  },
  // Create a generic Razorpay order for a cook booking / balance (payment-service).
  createCookPaymentOrder(bookingId: string, amountPaise: number, token: string) {
    return apiFetch<any>(`/api/v1/payments/order?bookingId=${bookingId}&amountPaise=${amountPaise}`, {
      method: 'POST', headers: { Authorization: `Bearer ${token}` },
    });
  },
  bookChef(data: object, token: string) {
    return apiFetch<any>('/api/v1/chef-bookings', {
      method: 'POST', body: JSON.stringify(data),
      headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    });
  },
  createEventBooking(data: object, token?: string) {
    return apiFetch<any>('/api/v1/chef-events', {
      method: 'POST', body: JSON.stringify(data),
      headers: { 'Content-Type': 'application/json', ...(token ? { Authorization: `Bearer ${token}` } : {}) },
    });
  },
  getMyChefBookings(token: string) {
    return apiFetch<any[]>('/api/v1/chef-bookings/my', { headers: { Authorization: `Bearer ${token}` } });
  },
  getMyEventBookings(token: string) {
    return apiFetch<any[]>('/api/v1/chef-events/my', { headers: { Authorization: `Bearer ${token}` } });
  },
  getChefBookingById(id: string, token?: string) {
    return apiFetch<any>(`/api/v1/chef-bookings/${id}`, token ? { headers: { Authorization: `Bearer ${token}` } } : undefined);
  },
  getEventBookingById(id: string, token?: string) {
    return apiFetch<any>(`/api/v1/chef-events/${id}`, token ? { headers: { Authorization: `Bearer ${token}` } } : undefined);
  },
  getEventActiveVendor(eventId: string, token?: string) {
    return apiFetch<any>(`/api/v1/chef-events/${eventId}/vendor`,
      token ? { headers: { Authorization: `Bearer ${token}` } } : undefined).catch(() => null);
  },
  cancelChefBooking(id: string, reason: string, token: string) {
    return apiFetch<any>(`/api/v1/chef-bookings/${id}/cancel?reason=${encodeURIComponent(reason)}`, {
      method: 'POST', headers: { Authorization: `Bearer ${token}` },
    });
  },
  cancelEvent(id: string, reason: string, token: string) {
    return apiFetch<any>(`/api/v1/chef-events/${id}/cancel?reason=${encodeURIComponent(reason)}`, {
      method: 'POST', headers: { Authorization: `Bearer ${token}` },
    });
  },
  rateChefBooking(id: string, rating: number, comment: string, token: string) {
    return apiFetch<any>(`/api/v1/chef-bookings/${id}/rate?rating=${rating}&comment=${encodeURIComponent(comment)}`, {
      method: 'POST', headers: { Authorization: `Bearer ${token}` },
    });
  },
  rateEventBooking(id: string, rating: number, comment: string, token: string) {
    return apiFetch<any>(`/api/v1/chef-events/${id}/rate?rating=${rating}&comment=${encodeURIComponent(comment)}`, {
      method: 'POST', headers: { Authorization: `Bearer ${token}` },
    });
  },
  confirmChefBookingPayment(id: string, razorpayOrderId: string, razorpayPaymentId: string, token: string) {
    return apiFetch<any>(`/api/v1/chef-bookings/${id}/confirm-payment?razorpayOrderId=${encodeURIComponent(razorpayOrderId)}&razorpayPaymentId=${encodeURIComponent(razorpayPaymentId)}`, {
      method: 'POST', headers: { Authorization: `Bearer ${token}` },
    });
  },
  payChefBookingBalance(id: string, razorpayOrderId: string, razorpayPaymentId: string, token: string) {
    return apiFetch<any>(`/api/v1/chef-bookings/${id}/pay-balance?razorpayOrderId=${encodeURIComponent(razorpayOrderId)}&razorpayPaymentId=${encodeURIComponent(razorpayPaymentId)}`, {
      method: 'POST', headers: { Authorization: `Bearer ${token}` },
    });
  },
  payEventBookingBalance(id: string, razorpayOrderId: string, razorpayPaymentId: string, token: string) {
    return apiFetch<any>(`/api/v1/chef-events/${id}/pay-balance?razorpayOrderId=${encodeURIComponent(razorpayOrderId)}&razorpayPaymentId=${encodeURIComponent(razorpayPaymentId)}`, {
      method: 'POST', headers: { Authorization: `Bearer ${token}` },
    });
  },
  // Mark the 60% advance paid on an auto-confirmed event booking (pandit/bespoke).
  markEventAdvancePaid(id: string, razorpayOrderId: string, razorpayPaymentId: string, token: string) {
    return apiFetch<any>(`/api/v1/chef-events/${id}/advance-paid?razorpayOrderId=${encodeURIComponent(razorpayOrderId)}&razorpayPaymentId=${encodeURIComponent(razorpayPaymentId)}`, {
      method: 'POST', headers: { Authorization: `Bearer ${token}` },
    });
  },
  // ── Partner (vendor) section ─────────────────────────────────────────────
  getMyServiceListings(token: string) {
    return apiFetch<any[]>('/api/v1/services/listings/me', { headers: { Authorization: `Bearer ${token}` } });
  },
  getMyVendorBookings(token: string) {
    return apiFetch<any[]>('/api/v1/chef-events/vendor/my', { headers: { Authorization: `Bearer ${token}` } });
  },
  getVendorOpenInquiries(token: string) {
    return apiFetch<any[]>('/api/v1/chef-events/vendor/inquiries', { headers: { Authorization: `Bearer ${token}` } });
  },
  // [{ bookingId, assignmentId, status, source, respondBy, payoutPaise }]
  getVendorAssignments(token: string) {
    return apiFetch<any[]>('/api/v1/chef-events/vendor/assignments', { headers: { Authorization: `Bearer ${token}` } });
  },
  claimEventBooking(eventId: string, token: string) {
    return apiFetch<any>(`/api/v1/chef-events/${eventId}/claim`, { method: 'POST', headers: { Authorization: `Bearer ${token}` } });
  },
  // Booking requests: optional revised total + note for the customer.
  acceptVendorBooking(eventId: string, token: string, quote?: { totalPaise?: number; note?: string }) {
    return apiFetch<any>(`/api/v1/chef-events/${eventId}/vendor-accept`, {
      method: 'POST', body: JSON.stringify(quote ?? {}),
      headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    });
  },
  declineVendorBooking(eventId: string, token: string, reason?: string) {
    return apiFetch<any>(`/api/v1/chef-events/${eventId}/vendor-decline${reason ? `?reason=${encodeURIComponent(reason)}` : ''}`, {
      method: 'POST', headers: { Authorization: `Bearer ${token}` },
    });
  },
  updateVendorEventLocation(eventId: string, lat: number, lng: number, token: string) {
    return apiFetch<any>(`/api/v1/chef-events/${eventId}/location?lat=${lat}&lng=${lng}`, {
      method: 'POST', headers: { Authorization: `Bearer ${token}` },
    });
  },
  startEventJobAsVendor(eventId: string, otp: string, token: string) {
    return apiFetch<any>(`/api/v1/chef-events/${eventId}/start-job-as-vendor?otp=${encodeURIComponent(otp)}`, {
      method: 'POST', headers: { Authorization: `Bearer ${token}` },
    });
  },
  completeEventAsVendor(eventId: string, token: string) {
    return apiFetch<any>(`/api/v1/chef-events/${eventId}/complete-as-vendor`, {
      method: 'POST', headers: { Authorization: `Bearer ${token}` },
    });
  },
  // Driver partner: odometer readings (+ tolls / parking paid) → final bill.
  settleDriverTrip(eventId: string, body: object, token: string) {
    return apiFetch<any>(`/api/v1/chef-events/${eventId}/driver-settle`, {
      method: 'POST', body: JSON.stringify(body),
      headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    });
  },
  // Driver partner: replace the whole rate card (validated server-side).
  setDriverRates(listingId: string, card: object, token: string) {
    return apiFetch<any>(`/api/v1/services/listings/${listingId}/driver-rates`, {
      method: 'PUT', body: JSON.stringify(card),
      headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    });
  },

  // Driver partner trip request, priced from the partner's rate card; the partner reviews it before payment.
  bookDriverPartner(listingId: string, data: object, token: string) {
    return apiFetch<any>(`/api/v1/services/listings/${listingId}/driver-book`, {
      method: 'POST', body: JSON.stringify(data),
      headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    });
  },
  // Ranked verified pandits for the customer's puja criteria (public, no PII).
  /** Prices of the fixed-price services as set by an admin: kind → item key → paise. */
  getFixedPrices() {
    return apiFetch<Record<string, Record<string, number>>>('/api/v1/services/fixed-prices');
  },
  matchPandits(criteria: object) {
    return apiFetch<any[]>('/api/v1/services/pandit/match', {
      method: 'POST', body: JSON.stringify(criteria), headers: { 'Content-Type': 'application/json' },
    }).catch(() => []);
  },

  createChefSubscription(data: object, token: string) {
    return apiFetch<any>('/api/v1/chef-subscriptions', {
      method: 'POST', body: JSON.stringify(data),
      headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    });
  },
  getMyChefSubscriptions(token: string) {
    return apiFetch<any[]>('/api/v1/chef-subscriptions/my', { headers: { Authorization: `Bearer ${token}` } });
  },
  getShoppingList(menuId: string, guests: number) {
    return apiFetch<any>(`/api/v1/chefs/menus/${menuId}/shopping-list?guests=${guests}`);
  },
  getDishCatalog(category?: string) {
    return apiFetch<any>(`/api/v1/dishes${category ? `?category=${category}` : ''}`).catch(() => null);
  },
  getEventPricing(chefId?: string) {
    return apiFetch<any[]>(`/api/v1/chef-events/pricing${chefId ? `?chefId=${chefId}` : ''}`).catch(() => []);
  },

  // ── Aashray donations ────────────────────────────────────────────────────
  createDonation(data: object, token?: string) {
    return apiFetch<any>('/api/v1/donations', {
      method: 'POST', body: JSON.stringify(data),
      headers: { 'Content-Type': 'application/json', ...(token ? { Authorization: `Bearer ${token}` } : {}) },
    });
  },
  verifyDonation(data: { razorpayOrderId: string; razorpayPaymentId: string; razorpaySignature: string }, token?: string) {
    return apiFetch<any>('/api/v1/donations/verify', {
      method: 'POST', body: JSON.stringify(data),
      headers: { 'Content-Type': 'application/json', ...(token ? { Authorization: `Bearer ${token}` } : {}) },
    });
  },
  getDonationStats() {
    return apiFetch<any>('/api/v1/donations/stats').catch(() => null);
  },
  getMyDonations(token: string, page = 0, size = 20) {
    return apiFetch<any>(`/api/v1/donations/my?page=${page}&size=${size}`, { headers: { Authorization: `Bearer ${token}` } });
  },

  // ── Flights ──────────────────────────────────────────────────────────────
  searchFlights(params: Record<string, string>) {
    const qs = new URLSearchParams(params).toString();
    return apiFetch<any>(`/api/v1/flights/search?${qs}`);
  },
  createFlightBooking(body: object, token: string) {
    return apiFetch<any>('/api/v1/flights/book', {
      method: 'POST', body: JSON.stringify(body),
      headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    });
  },
  createFlightPaymentOrder(bookingId: string, token: string) {
    return apiFetch<{
      bookingId: string; bookingRef: string; amountPaise: number; currency: string;
      razorpayEnabled: boolean; razorpayKeyId?: string; razorpayOrderId?: string;
    }>(`/api/v1/flights/${bookingId}/payment-order`, {
      method: 'POST', headers: { Authorization: `Bearer ${token}` },
    });
  },
  confirmFlightPayment(
    bookingId: string,
    payment: { razorpayOrderId?: string; razorpayPaymentId?: string; razorpaySignature?: string },
    token: string,
  ) {
    return apiFetch<any>(`/api/v1/flights/${bookingId}/confirm-payment`, {
      method: 'POST', body: JSON.stringify(payment),
      headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    });
  },
  cancelFlightBooking(bookingId: string, token: string) {
    return apiFetch<any>(`/api/v1/flights/${bookingId}/cancel`, {
      method: 'POST', headers: { Authorization: `Bearer ${token}` },
    });
  },
  getFlightBooking(bookingId: string, token: string) {
    return apiFetch<any>(`/api/v1/flights/${bookingId}`, {
      headers: { Authorization: `Bearer ${token}` },
    });
  },
  getMyFlights(token: string, page = 0, size = 10) {
    return apiFetch<any>(`/api/v1/flights/my?page=${page}&size=${size}&sort=createdAt,desc`, {
      headers: { Authorization: `Bearer ${token}` },
    });
  },

  // ── Agreements (Value-Added Services) ────────────────────────────────────
  getMyAgreements(token: string) {
    return apiFetch<any[]>('/api/v1/agreements/my', { headers: { Authorization: `Bearer ${token}` } });
  },
  calculateStampDuty(state: string, agreementType: string, propertyValuePaise: number) {
    return apiFetch<any>(`/api/v1/agreements/stamp-duty/calculate?state=${encodeURIComponent(state)}&agreementType=${agreementType}&propertyValuePaise=${propertyValuePaise}`, {
      method: 'POST',
    });
  },
  createAgreement(data: object, token: string) {
    return apiFetch<any>('/api/v1/agreements', {
      method: 'POST', body: JSON.stringify(data),
      headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    });
  },
  getAgreementDetail(id: string, token: string) {
    return apiFetch<any>(`/api/v1/agreements/${id}`, { headers: { Authorization: `Bearer ${token}` } });
  },
  generateAgreementDraft(id: string, token: string) {
    return apiFetch<any>(`/api/v1/agreements/${id}/generate-draft`, {
      method: 'POST', headers: { Authorization: `Bearer ${token}` },
    });
  },
  updateAgreementTerms(id: string, data: object, token: string) {
    return apiFetch<any>(`/api/v1/agreements/${id}/terms`, {
      method: 'PATCH', body: JSON.stringify(data),
      headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    });
  },

  // ── Legal verification (Value-Added Services) ────────────────────────────
  getLegalPackages() {
    return apiFetch<any[]>('/api/v1/legal/packages').catch(() => [] as any[]);
  },
  getMyLegalCases(token: string) {
    return apiFetch<any[]>('/api/v1/legal/cases/my', { headers: { Authorization: `Bearer ${token}` } });
  },
  createLegalCase(data: object, token: string) {
    return apiFetch<any>('/api/v1/legal/cases', {
      method: 'POST', body: JSON.stringify(data),
      headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    });
  },
  getLegalCase(id: string, token: string) {
    return apiFetch<any>(`/api/v1/legal/cases/${id}`, { headers: { Authorization: `Bearer ${token}` } });
  },
  getLegalCaseDocuments(id: string, token: string) {
    return apiFetch<any[]>(`/api/v1/legal/cases/${id}/documents`, { headers: { Authorization: `Bearer ${token}` } }).catch(() => [] as any[]);
  },
  scheduleLegalConsultation(id: string, scheduledAt: string, token: string) {
    return apiFetch<any>(`/api/v1/legal/cases/${id}/consultation`, {
      method: 'POST', body: JSON.stringify({ scheduledAt }),
      headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    });
  },

  // ── Home Interiors (Value-Added Services) ────────────────────────────────
  getInteriorDesigners(city?: string) {
    return apiFetch<any[]>(`/api/v1/interiors/designers${city ? `?city=${encodeURIComponent(city)}` : ''}`).catch(() => [] as any[]);
  },
  getInteriorMaterials(category?: string) {
    return apiFetch<any[]>(`/api/v1/interiors/materials/catalog${category ? `?category=${category}` : ''}`).catch(() => [] as any[]);
  },
  bookInteriorConsultation(data: object, token: string) {
    return apiFetch<any>('/api/v1/interiors/consultation', {
      method: 'POST', body: JSON.stringify(data),
      headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    });
  },
  getMyInteriorProjects(token: string) {
    return apiFetch<any[]>('/api/v1/interiors/projects/my', { headers: { Authorization: `Bearer ${token}` } }).catch(() => [] as any[]);
  },
  getInteriorProject(id: string, token: string) {
    return apiFetch<any>(`/api/v1/interiors/projects/${id}`, { headers: { Authorization: `Bearer ${token}` } });
  },
  getInteriorRooms(id: string, token: string) {
    return apiFetch<any[]>(`/api/v1/interiors/projects/${id}/rooms`, { headers: { Authorization: `Bearer ${token}` } }).catch(() => [] as any[]);
  },
  getInteriorMilestones(id: string, token: string) {
    return apiFetch<any[]>(`/api/v1/interiors/projects/${id}/milestones`, { headers: { Authorization: `Bearer ${token}` } }).catch(() => [] as any[]);
  },
  getInteriorQuote(id: string, token: string) {
    return apiFetch<any>(`/api/v1/interiors/projects/${id}/quote`, { headers: { Authorization: `Bearer ${token}` } }).catch(() => null);
  },

  // ── Broker ───────────────────────────────────────────────────────────────
  getBrokerProfile(token: string) {
    return apiFetch<any>('/api/v1/brokers/me', { headers: { Authorization: `Bearer ${token}` } });
  },
  registerBroker(data: object, token: string) {
    return apiFetch<any>('/api/v1/brokers/register', {
      method: 'POST', body: JSON.stringify(data),
      headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    });
  },

  // ── Services storefront (public) ─────────────────────────────────────────
  getStorefront(slug: string) {
    return apiFetch<any>(`/api/v1/services/listings/by-slug/${encodeURIComponent(slug)}`);
  },
  getStorefrontItems(listingId: string) {
    return apiFetch<any[]>(`/api/v1/services/listings/${listingId}/items`).catch(() => [] as any[]);
  },
  getStorefrontReviews(listingId: string) {
    return apiFetch<any[]>(`/api/v1/services/listings/${listingId}/reviews`).catch(() => [] as any[]);
  },
  // Public browse of VERIFIED service listings (e.g. CAKE_DESIGNER vendors).
  browseServiceListings(params: { serviceType?: string; city?: string; availableOn?: string } = {}) {
    const qs = new URLSearchParams();
    if (params.serviceType) qs.set('serviceType', params.serviceType);
    if (params.city) qs.set('city', params.city);
    if (params.availableOn) qs.set('availableOn', params.availableOn);
    const q = qs.toString();
    return apiFetch<any[]>(`/api/v1/services/listings${q ? `?${q}` : ''}`).catch(() => [] as any[]);
  },

  // ── Builder project edit ─────────────────────────────────────────────────
  updateBuilderProject(id: string, data: object, token: string) {
    return apiFetch<any>(`/api/v1/builder-projects/${id}`, {
      method: 'PUT', body: JSON.stringify(data),
      headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    });
  },
  updateUnitType(unitTypeId: string, data: object, token: string) {
    return apiFetch<any>(`/api/v1/builder-projects/unit-types/${unitTypeId}`, {
      method: 'PUT', body: JSON.stringify(data),
      headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    });
  },
  deleteUnitType(unitTypeId: string, token: string) {
    return apiFetch<void>(`/api/v1/builder-projects/unit-types/${unitTypeId}`, {
      method: 'DELETE', headers: { Authorization: `Bearer ${token}` },
    });
  },

  // ── Single booking (resume / modify pending) ─────────────────────────────
  getBooking(id: string, token: string) {
    return apiFetch<any>(`/api/v1/bookings/${id}`, { headers: { Authorization: `Bearer ${token}` } });
  },

  // ── Coupons ──────────────────────────────────────────────────────────────
  validateCoupon(body: { code: string; listingId: string; subtotalPaise: number }, token?: string) {
    return apiFetch<{ valid: boolean; code: string; message: string; discountPaise: number; discountType: string | null }>(
      '/api/v1/coupons/validate',
      {
        method: 'POST', body: JSON.stringify(body),
        headers: token ? { Authorization: `Bearer ${token}` } : {},
      },
    );
  },

  // ── Insurance & Loans marketplace ────────────────────────────────────────
  getInsuranceProducts() {
    return apiFetch<any[]>('/api/v1/insurance/marketplace/products').catch(() => [] as any[]);
  },
  quoteInsurance(body: { coverageType: string; tenureDays?: number; ageYears?: number }) {
    return apiFetch<any>('/api/v1/insurance/marketplace/quote', {
      method: 'POST', body: JSON.stringify(body),
    });
  },
  compareInsurance(body: { coverageType: string; tenureDays?: number; ages?: number[]; originCode?: string; destinationCode?: string }) {
    return apiFetch<{ plans: any[] }>('/api/v1/insurance/marketplace/compare', {
      method: 'POST', body: JSON.stringify(body),
    });
  },
  createInsuranceOrder(body: { quoteId?: string; coverageType: string; fullName: string; contactEmail: string; contactPhone: string; bookingId?: string; addOnCodes?: string[] }, token: string) {
    return apiFetch<any>('/api/v1/insurance/marketplace/create-order', {
      method: 'POST', body: JSON.stringify(body),
      headers: { Authorization: `Bearer ${token}` },
    });
  },
  confirmInsurancePayment(body: { policyId: string; razorpayOrderId?: string; razorpayPaymentId?: string; razorpaySignature?: string }, token: string) {
    return apiFetch<any>('/api/v1/insurance/marketplace/confirm-payment', {
      method: 'POST', body: JSON.stringify(body),
      headers: { Authorization: `Bearer ${token}` },
    });
  },
  getMyInsurancePolicies(token: string) {
    return apiFetch<{ content: any[] }>('/api/v1/insurance/my', { headers: { Authorization: `Bearer ${token}` } })
      .catch(() => ({ content: [] as any[] }));
  },
  insuranceAdvisorCallback(body: { name: string; phone: string; email?: string; product?: string; coverageType?: string; city?: string; preferredTime?: string; notes?: string }, token?: string) {
    return apiFetch<any>('/api/v1/insurance/marketplace/advisor-callback', {
      method: 'POST', body: JSON.stringify(body),
      headers: token ? { Authorization: `Bearer ${token}` } : {},
    });
  },
  insuranceCertificateUrl(policyRef: string) {
    return `${BASE_URL}/api/v1/insurance/certificate/${policyRef}`;
  },

  // ── Agreements: e-Stamp + Aadhaar eSign ──────────────────────────────────
  estampAgreement(id: string, token: string) {
    return apiFetch<any>(`/api/v1/agreements/${id}/estamp`, {
      method: 'POST', headers: { Authorization: `Bearer ${token}` },
    });
  },
  initiateAgreementEsign(id: string, token: string) {
    return apiFetch<{ documentId: string; status: string; signerLinks: { partyRef: string; signingUrl: string }[] }>(
      `/api/v1/agreements/${id}/esign`,
      { method: 'POST', headers: { Authorization: `Bearer ${token}` } },
    );
  },
  getAgreementEsignStatus(id: string) {
    return apiFetch<any>(`/api/v1/agreements/${id}/esign/status`);
  },
  signAgreement(id: string, partyId: string, token: string) {
    return apiFetch<any>(`/api/v1/agreements/${id}/sign/${partyId}`, {
      method: 'POST', headers: { Authorization: `Bearer ${token}` },
    });
  },

  // ── Generic media upload (proxy through backend, avoids S3 CORS) ──────────
  async uploadGenericFile(uri: string, folder: string, token: string): Promise<string> {
    const filename = uri.split('/').pop() ?? 'upload.jpg';
    const match = /\.(\w+)$/.exec(filename);
    const type = match ? `image/${match[1]}` : 'image/jpeg';
    const formData = new FormData();
    formData.append('file', { uri, name: filename, type } as any);
    const res = await fetch(`${BASE_URL}/api/v1/media/upload/generic?folder=${encodeURIComponent(folder)}`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'multipart/form-data' },
      body: formData,
    });
    if (!res.ok) {
      let msg = `HTTP ${res.status}`;
      try { const b = await res.json(); msg = b.detail ?? b.message ?? b.error ?? b.title ?? msg; } catch {}
      throw new Error(msg);
    }
    const data = await res.json();
    return data.publicUrl ?? data.url ?? data.cdnUrl ?? '';
  },
};
