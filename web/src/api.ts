import axios from 'axios'
import type { components, operations } from './api.generated'

type Schema = components['schemas']

// Keep HTTP responses available for feature-specific error messages. Network failures still reject.
const http = axios.create({ validateStatus: () => true })

export function isSuccess(status: number) {
  return status >= 200 && status < 300
}

export function isAuthError(status: number) {
  return status === 401 || status === 403
}

const checkoutTimeout = 15000

function checkoutRequest(session: Schema['Session']) {
  return { ...csrf(session), timeout: checkoutTimeout }
}

function csrf(session: Schema['Session']) {
  return { headers: { [session.csrfHeader]: session.csrfToken } }
}

const listing = (id: string) => `/api/listings/${encodeURIComponent(id)}`
const ownerListing = (id: string) => `/api/owner/listings/${encodeURIComponent(id)}`
const booking = (id: string) => `/api/renter/bookings/${encodeURIComponent(id)}`
const conversation = (id: string) => `/api/conversations/${encodeURIComponent(id)}`
const messages = (id: string) => `${conversation(id)}/messages`

export const api = {
  searchListings: (params: operations['searchListings']['parameters']['query'], signal: AbortSignal) =>
    http.get<Schema['ListingSearchResult']>('/api/listings', { params, signal }),
  listing: (id: string, signal: AbortSignal) =>
    http.get<Schema['ListingDetails']>(listing(id), { signal }),
  estimateStay: (id: string, params: Schema['StayDates'], signal: AbortSignal) =>
    http.get<Schema['StayPrice']>(`${listing(id)}/stay-estimate`, { params, signal }),
  issueQuote: (id: string, dates: Schema['StayDates']) =>
    http.post<Schema['Quote']>(`${listing(id)}/stay-quotes`, dates),
  acceptQuote: (quoteId: string, session: Schema['Session']) =>
    http.put<Schema['Hold']>(`/api/renter/holds/${encodeURIComponent(quoteId)}`, undefined, csrf(session)),
  renterSession: (signal: AbortSignal) => http.get<Schema['Session']>('/api/renter/session', { signal }),
  holds: (signal: AbortSignal) => http.get<Schema['Hold'][]>('/api/renter/holds', { signal, timeout: checkoutTimeout }),
  bookings: (signal: AbortSignal) => http.get<Schema['Booking'][]>('/api/renter/bookings', { signal, timeout: checkoutTimeout }),
  payBooking: (id: string, payment: Schema['DemoPayment'], session: Schema['Session']) =>
    http.put<Schema['Booking']>(booking(id), payment, checkoutRequest(session)),
  paymentAttempt: (id: string, signal: AbortSignal) =>
    http.get<Schema['PaymentAttempt']>(`${booking(id)}/payment-attempt`, { signal, timeout: checkoutTimeout }),
  startPaymentAttempt: (id: string, session: Schema['Session']) =>
    http.put<Schema['PaymentAttempt']>(`${booking(id)}/payment-attempt`, undefined, checkoutRequest(session)),
  bookingLocation: (id: string, signal: AbortSignal) =>
    http.get<Schema['PrivateLocation']>(`${booking(id)}/location`, { signal, timeout: checkoutTimeout }),
  cancelBooking: (id: string, session: Schema['Session']) =>
    http.put<Schema['Booking']>(`${booking(id)}/cancellation`, undefined, checkoutRequest(session)),
  openConversation: (listingId: string, session: Schema['Session']) =>
    http.put<Schema['Conversation']>(`/api/renter/conversations/${encodeURIComponent(listingId)}`, undefined, csrf(session)),
  inbox: (signal: AbortSignal) => http.get<Schema['Inbox']>('/api/conversations', { signal }),
  markConversationRead: (id: string, throughSequence: number, session: Schema['Session']) =>
    http.put<void>(`${conversation(id)}/read`, { throughSequence }, csrf(session)),
  conversationEventsUrl: (id: string) => `${conversation(id)}/events`,
  messages: (id: string, params: operations['readMessages']['parameters']['query'], signal?: AbortSignal) =>
    http.get<Schema['ConversationMessage'][]>(messages(id), { params, signal }),
  sendMessage: (id: string, clientMessageId: string,
    body: operations['sendMessage']['requestBody']['content']['application/json'], session: Schema['Session']) =>
    http.put<Schema['ConversationMessage']>(`${messages(id)}/${encodeURIComponent(clientMessageId)}`, body, csrf(session)),
  ownerSession: (signal: AbortSignal) => http.get<Schema['Session']>('/api/owner/session', { signal }),
  ownerListings: (signal: AbortSignal) => http.get<Schema['OwnerListing'][]>('/api/owner/listings', { signal }),
  createListing: (draft: Schema['ListingDraft'], session: Schema['Session']) =>
    http.post<Schema['OwnerListing']>('/api/owner/listings', draft, csrf(session)),
  editListing: (id: string, draft: Schema['ListingEdit'], session: Schema['Session']) =>
    http.put<Schema['OwnerListing'] | Schema['Problem']>(ownerListing(id), draft, csrf(session)),
  setPublication: (id: string, publication: Schema['Publication'], session: Schema['Session']) =>
    http.put<Schema['OwnerListing'] | Schema['Problem']>(`${ownerListing(id)}/publication`, publication, csrf(session)),
  ownerPhotos: (id: string, signal: AbortSignal) =>
    http.get<Schema['ListingPhoto'][]>(`${ownerListing(id)}/photos`, { signal }),
  uploadListingPhoto: (id: string, photoId: string, file: File, session: Schema['Session']) => {
    const body = new FormData()
    body.set('file', file)
    return http.put<Schema['ListingPhoto'] | Schema['Problem']>(
      `${ownerListing(id)}/photos/${encodeURIComponent(photoId)}`, body, csrf(session))
  },
  removeListingPhoto: (id: string, photoId: string, session: Schema['Session']) =>
    http.delete<void>(`${ownerListing(id)}/photos/${encodeURIComponent(photoId)}`, csrf(session)),
  ownerPhotoUrl: (id: string, photoId: string) => `${ownerListing(id)}/photos/${encodeURIComponent(photoId)}/preview`,
  listingPhotoUrl: (id: string, photoId: string, size: 'full' | 'thumbnail' = 'full') =>
    `${listing(id)}/photos/${encodeURIComponent(photoId)}${size === 'thumbnail' ? '?thumbnail=true' : ''}`,
  ownerCalendar: (month: string, signal: AbortSignal) =>
    http.get<Schema['ListingMonth'][]>('/api/owner/calendar', { params: { month }, signal }),
  listingRates: (id: string, signal: AbortSignal) =>
    http.get<Schema['ListingRates']>(`${ownerListing(id)}/rates`, { signal }),
  setListingRate: (id: string, rateId: string, change: Schema['RateChange'], session: Schema['Session']) =>
    http.put<Schema['Problem'] | undefined>(`${ownerListing(id)}/rates/${encodeURIComponent(rateId)}`, change, csrf(session)),
  removeListingRate: (id: string, rateId: string, expectedRevision: number, session: Schema['Session']) =>
    http.delete<Schema['Problem'] | undefined>(`${ownerListing(id)}/rates/${encodeURIComponent(rateId)}`,
      { ...csrf(session), params: { expectedRevision } }),
  confirmedStays: (id: string, signal: AbortSignal) =>
    http.get<Schema['ConfirmedStay'][]>(`${ownerListing(id)}/bookings`, { signal }),
  calendarBlocks: (id: string, signal: AbortSignal) =>
    http.get<Schema['CalendarBlock'][]>(`${ownerListing(id)}/blocks`, { signal }),
  createCalendarBlock: (id: string, dates: Schema['StayDates'], session: Schema['Session']) =>
    http.post<Schema['CalendarBlock']>(`${ownerListing(id)}/blocks`, dates, csrf(session)),
  deleteCalendarBlock: (id: string, blockId: string, session: Schema['Session']) =>
    http.delete<void>(`${ownerListing(id)}/blocks/${encodeURIComponent(blockId)}`, csrf(session)),
}
