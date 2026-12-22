#!/usr/bin/env bash
set -euo pipefail

model_dir=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
work_dir=$(mktemp -d)
trap 'rm -r -- "$work_dir"' EXIT

version=1.7.4
checksum=936a262061c914694dfd669a543be24573c45d5aa0ff20a8b96b23d01e050e88
cache_dir="${XDG_CACHE_HOME:-$HOME/.cache}/rento"
jar="$cache_dir/tla2tools-$version.jar"

mkdir -p "$cache_dir"
if [[ ! -f "$jar" ]]; then
    curl -fsSL --retry 2 -o "$work_dir/tla2tools.jar" \
        "https://github.com/tlaplus/tlaplus/releases/download/v$version/tla2tools.jar"
    printf '%s  %s\n' "$checksum" "$work_dir/tla2tools.jar" | sha256sum --check
    mv -- "$work_dir/tla2tools.jar" "$jar"
fi
printf '%s  %s\n' "$checksum" "$jar" | sha256sum --check

cp "$model_dir"/*.tla "$model_dir"/*.cfg "$work_dir/"
cd "$work_dir"
java -cp "$jar" pcal.trans -nocfg PaymentCheckout.tla

run_tlc() {
    java -XX:+UseParallelGC -cp "$jar" tlc2.TLC -workers 2 \
        -metadir "$work_dir/states-$2" -config "$2.cfg" "$1.tla"
}

for model in PaymentCheckout ReservationCalendar ListingPhotos Conversations Refunds ExceptionalCapture ExceptionalCaptureRecovery; do
    if ! run_tlc "$model" "$model" > "$model.log" 2>&1; then
        cat "$model.log" >&2
        exit 1
    fi
    printf '%s  ' "$model"
    grep '^[0-9].*states generated' "$model.log"
done

expect_counterexample() {
    local model=$1 setting=$2 invariant=$3 status=0
    sed "s/$setting = TRUE/$setting = FALSE/" "$model.cfg" > "$setting.cfg"
    if [[ "$setting" == FixVoidLink ]]; then
        # The historical implementation lacked both the storage and API guards.
        sed -i 's/ClearVoidLink = TRUE/ClearVoidLink = FALSE/;/VoidErasesLink/d' "$setting.cfg"
    fi
    run_tlc "$model" "$setting" > "$setting.log" 2>&1 || status=$?
    if [[ "$status" != 12 ]] || ! grep -Fq "Invariant $invariant is violated." "$setting.log"; then
        cat "$setting.log" >&2
        echo "Expected a counterexample for $invariant (TLC exit $status)." >&2
        exit 1
    fi
    echo "$model detected the expected violation of $invariant"
    if [[ "${SHOW_TRACES:-0}" == 1 ]]; then
        cat "$setting.log"
    fi
}

expect_counterexample PaymentCheckout ClearVoidLink VoidErasesLink
expect_counterexample PaymentCheckout FixVoidLink NoCheckoutDuringVoid
expect_counterexample PaymentCheckout FixNotificationRace NotificationRetained
expect_counterexample PaymentCheckout RecoverAtLimit CreationResumable
expect_counterexample ReservationCalendar RecheckPrice CurrentQuote
expect_counterexample ReservationCalendar ProtectAccepted Protected
expect_counterexample ReservationCalendar ExcludeOverlap Exclusive
expect_counterexample ListingPhotos LockDraft PublishedStable
expect_counterexample ListingPhotos KeepTombstones DeletedStaysDeleted
expect_counterexample ListingPhotos CheckCapacity WithinLimit
expect_counterexample Conversations CheckMember MemberWrites
expect_counterexample Conversations Deduplicate UniqueSend
expect_counterexample Conversations MonotoneCursor ReadProgress
expect_counterexample Refunds DurableObligation ObligationExists
expect_counterexample Refunds SingleSubmit BoundedRefund
expect_counterexample Refunds VerifyEvidence VerifiedFinal
expect_counterexample Refunds ProtectReplacement ReplacementProtected
expect_counterexample Refunds CurrentLease NoStaleWrite
expect_counterexample Refunds RememberObservation ObservedMarker
expect_counterexample Refunds FreshBudget SubmissionBudget
expect_counterexample Refunds ResumeUnsent UnsentRecovery

sed 's/DeadlineReview = TRUE/DeadlineReview = FALSE/' Refunds.cfg > RefundDeadline.cfg
status=0
run_tlc Refunds RefundDeadline > RefundDeadline.log 2>&1 || status=$?
if [[ "$status" != 13 ]] || ! grep -Fq 'Temporal properties were violated' RefundDeadline.log; then
    cat RefundDeadline.log >&2
    echo "Expected a liveness counterexample for the refund deadline (TLC exit $status)." >&2
    exit 1
fi
echo "Refunds detected the expected violation of Resolved"
expect_counterexample ExceptionalCapture RequireEvidence VerifiedDebt
expect_counterexample ExceptionalCapture DurableRefund AtomicDebt
expect_counterexample ExceptionalCapture ProtectReplacement ReplacementProtected
expect_counterexample ExceptionalCaptureRecovery PromoteLegacyEvent ReplayQueues
expect_counterexample ExceptionalCaptureRecovery RecoverUnknownOrder OperatorQueues
expect_counterexample ExceptionalCaptureRecovery RecheckReference UnambiguousRecovery
