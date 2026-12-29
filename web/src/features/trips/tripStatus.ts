import type { components } from '../../api.generated'

type Booking = components['schemas']['Booking']
type Attempt = components['schemas']['PaymentAttempt']
type Refund = components['schemas']['RefundSummary']

type StatusPresentation = { label: string; color: string; detail?: string }

const bookingStatuses: Record<Booking['status'], StatusPresentation> = {
  CAPTURE_PENDING: { label: 'Payment pending', color: 'yellow', detail: 'We are waiting for payment confirmation. Your booking is still being processed.' },
  CONFIRMED: { label: 'Confirmed', color: 'pine' },
  CANCELLED: { label: 'Cancelled', color: 'gray', detail: 'These dates have been released.' },
  PAYMENT_FAILED: { label: 'Payment failed', color: 'red', detail: 'This booking is no longer reserved. Request a fresh quote if you want to try again.' },
}

export function bookingStatus(booking: Booking): StatusPresentation {
  if (booking.refund?.purpose === 'FAILED_BOOKING') {
    return {
      label: 'Booking could not be fulfilled',
      color: 'red',
      detail: booking.refund.status === 'REFUNDED'
        ? 'The stay could not be booked. The payment has been refunded in full.'
        : 'Payment was collected, but the stay could not be booked. A full refund is owed.',
    }
  }
  if (booking.status === 'CAPTURE_PENDING' && booking.checkoutMode === 'DEMO') {
    return { ...bookingStatuses.CAPTURE_PENDING, label: 'Processing demo payment…' }
  }
  return bookingStatuses[booking.status]
}

export const paymentStatuses: Record<Attempt['status'], StatusPresentation> = {
  CREATING: { label: 'Starting checkout…', color: 'yellow', detail: 'Please wait while the payment provider prepares checkout.' },
  AWAITING_AUTHORIZATION: { label: 'Awaiting authorization', color: 'yellow' },
  CAPTURE_PENDING: { label: 'Payment pending…', color: 'yellow', detail: 'Waiting for the provider to confirm payment.' },
  CAPTURED: { label: 'Payment received', color: 'pine', detail: 'Checking the booking result.' },
  FAILED: { label: 'Payment failed', color: 'red', detail: 'Request a fresh quote.' },
  EXPIRED: { label: 'Payment expired', color: 'gray', detail: 'Request a fresh quote.' },
}

export const refundStatuses: Record<Refund['status'], StatusPresentation> = {
  PENDING: { label: 'Pending', color: 'yellow', detail: 'Waiting for the payment provider to confirm the refund.' },
  REFUNDED: { label: 'Refunded', color: 'pine', detail: 'The provider has confirmed the refund.' },
  REVIEW: { label: 'Under review', color: 'orange', detail: 'The refund needs further review. Check back here for updates.' },
}
