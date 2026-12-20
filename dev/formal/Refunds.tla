---- MODULE Refunds ----
EXTENDS Naturals
CONSTANTS DurableObligation, SingleSubmit, VerifyEvidence, ProtectReplacement, CurrentLease,
          RememberObservation, FreshBudget, ResumeUnsent, DeadlineReview
Workers == {"A", "B"}
Limit == 2
VARIABLES booking, obligation, cutoff, calendar, marked, returned, evidence,
          status, replaced, lease, permits, staleWrite, recovery
vars == <<booking, obligation, cutoff, calendar, marked, returned, evidence,
          status, replaced, lease, permits, staleWrite, recovery>>
Init == booking = "confirmed" /\ obligation = FALSE /\ cutoff = FALSE
    /\ calendar = "original" /\ marked = FALSE /\ returned = 0 /\ evidence = {}
    /\ status = "none" /\ replaced = FALSE /\ lease = "none" /\ permits = {} /\ staleWrite = FALSE
    /\ recovery = [age |-> 0, failures |-> 0, observed |-> FALSE, notified |-> FALSE,
                    lastAction |-> "none"]
Cancel == /\ booking = "confirmed" /\ ~cutoff
    /\ booking' = "cancelled" /\ calendar' = "none"
    /\ obligation' = DurableObligation /\ status' = "pending"
    /\ UNCHANGED <<cutoff, marked, returned, evidence, replaced, lease, permits, staleWrite, recovery>>
Replay == /\ booking = "cancelled" /\ UNCHANGED vars
Claim(w) == /\ status = "pending" /\ obligation /\ lease = "none" /\ recovery.age < Limit
    /\ lease' = w /\ evidence' = evidence \ {w}
    /\ recovery' = [recovery EXCEPT !.notified = FALSE]
    /\ UNCHANGED <<booking, obligation, cutoff, calendar, marked, returned, status, replaced, permits, staleWrite>>
Expire == /\ lease # "none" /\ lease' = "none"
    /\ UNCHANGED <<booking, obligation, cutoff, calendar, marked, returned, evidence, status, replaced, permits, staleWrite, recovery>>
\* A restored database may lack the marker for an already accepted refund.
Restored == /\ status = "pending" /\ ~marked /\ returned = 0 /\ permits = {} /\ lease = "none"
    /\ returned' = 1
    /\ UNCHANGED <<booking, obligation, cutoff, calendar, marked, evidence, status, replaced, lease, permits, staleWrite, recovery>>
\* The initial list can be empty, including after a lost response. Durable observation blocks submission.
\* Restore admission assumes provider history is reconciled before enabling workers.
Mark(w) == /\ status = "pending" /\ lease = w /\ recovery.age < Limit
    /\ (~marked \/ ~SingleSubmit)
    /\ (~recovery.observed \/ ~RememberObservation \/ ~SingleSubmit)
    /\ (returned = 0 \/ recovery.observed \/ marked)
    /\ marked' = TRUE /\ permits' = permits \cup {w}
    /\ recovery' = [recovery EXCEPT !.failures = IF FreshBudget THEN 0 ELSE @, !.lastAction = "mark"]
    /\ UNCHANGED <<booking, obligation, cutoff, calendar, returned, evidence, status, replaced, lease, staleWrite>>
Submit(w) == /\ w \in permits /\ returned < 2
    /\ permits' = permits \ {w} /\ returned' = returned + 1
    /\ UNCHANGED <<booking, obligation, cutoff, calendar, marked, evidence, status, replaced, lease, staleWrite, recovery>>
\* Acknowledgment can be lost. A successful response leaves work pending for retrieval.
Acknowledge(w) == /\ status = "pending" /\ lease = w /\ marked /\ returned = 1
    /\ recovery' = [recovery EXCEPT !.observed = TRUE, !.failures = 0, !.lastAction = "ack"]
    /\ status' = (IF ~FreshBudget /\ recovery.failures = Limit - 1 THEN "review" ELSE "pending")
    /\ lease' = "none"
    /\ UNCHANGED <<booking, obligation, cutoff, calendar, marked, returned, evidence, replaced, permits, staleWrite>>
\* The provider can explicitly reject a submission because settlement is incomplete.
Deferred(w) == /\ status = "pending" /\ lease = w /\ w \in permits /\ returned = 0
    /\ permits' = permits \ {w} /\ marked' = FALSE /\ lease' = "none"
    /\ UNCHANGED <<booking, obligation, cutoff, calendar, returned, evidence, status, replaced, staleWrite, recovery>>
Pending(w) == /\ status = "pending" /\ lease = w /\ returned = 1
    /\ recovery' = [recovery EXCEPT !.observed = TRUE, !.failures = 0, !.lastAction = "observation"]
    /\ marked' = (marked \/ RememberObservation) /\ lease' = "none"
    /\ UNCHANGED <<booking, obligation, cutoff, calendar, returned, evidence, status, replaced, permits, staleWrite>>
Retrieve(w) == /\ lease = w /\ returned = 1 /\ evidence' = evidence \cup {w}
    /\ UNCHANGED <<booking, obligation, cutoff, calendar, marked, returned, status, replaced, lease, permits, staleWrite, recovery>>
Finish(w) == /\ status = "pending" /\ (lease = w \/ ~CurrentLease)
    /\ (w \in evidence \/ ~VerifyEvidence)
    /\ status' = "refunded" /\ lease' = "none"
    /\ calendar' = (IF ProtectReplacement THEN calendar ELSE "none")
    /\ staleWrite' = (lease # w)
    /\ recovery' = [recovery EXCEPT !.lastAction = "finish"]
    /\ UNCHANGED <<booking, obligation, cutoff, marked, returned, evidence, replaced, permits>>
Failure(w) == /\ status = "pending" /\ lease = w /\ recovery.failures < Limit
    /\ recovery' = [recovery EXCEPT !.failures = @ + 1, !.lastAction = "failure"]
    /\ status' = (IF recovery.failures = Limit - 1 THEN "review" ELSE status)
    /\ lease' = "none"
    /\ UNCHANGED <<booking, obligation, cutoff, calendar, marked, returned, evidence, replaced, permits, staleWrite>>
Notify == /\ status = "pending" /\ ~recovery.notified
    /\ recovery' = [recovery EXCEPT !.notified = TRUE]
    /\ UNCHANGED <<booking, obligation, cutoff, calendar, marked, returned, evidence, status, replaced, lease, permits, staleWrite>>
DuplicateNotify == /\ recovery.notified /\ UNCHANGED vars
Tick == /\ status = "pending" /\ recovery.age < Limit
    /\ recovery' = [recovery EXCEPT !.age = @ + 1]
    /\ UNCHANGED <<booking, obligation, cutoff, calendar, marked, returned, evidence, status, replaced, lease, permits, staleWrite>>
Review == /\ obligation /\ status = "pending" /\ lease = "none" /\ recovery.age = Limit /\ DeadlineReview
    /\ status' = "review"
    /\ recovery' = [recovery EXCEPT !.lastAction = "review"]
    /\ UNCHANGED <<booking, obligation, cutoff, calendar, marked, returned, evidence, replaced, lease, permits, staleWrite>>
Resume == /\ status = "review" /\ ~marked /\ ~recovery.observed /\ returned = 0
    /\ status' = "pending" /\ marked' = ~ResumeUnsent
    /\ recovery' = [recovery EXCEPT !.age = 0, !.failures = 0, !.lastAction = "resume"]
    /\ UNCHANGED <<booking, obligation, cutoff, calendar, returned, evidence, replaced, lease, permits, staleWrite>>
Next == Cancel \/ Replay \/ Expire \/ Review \/ Resume \/ Tick \/ Notify \/ DuplicateNotify \/ Restored
    \/ \E w \in Workers : Claim(w) \/ Mark(w) \/ Submit(w) \/ Retrieve(w) \/ Finish(w)
                         \/ Pending(w) \/ Acknowledge(w) \/ Deferred(w) \/ Failure(w)
    \/ (cutoff' = TRUE /\ UNCHANGED <<booking, obligation, calendar, marked, returned, evidence, status, replaced, lease, permits, staleWrite, recovery>>)
    \/ (calendar = "none" /\ calendar' = "replacement" /\ replaced' = TRUE
        /\ UNCHANGED <<booking, obligation, cutoff, marked, returned, evidence, status, lease, permits, staleWrite, recovery>>)
Spec == Init /\ [][Next]_vars
\* Time progresses while obligations are pending. Leases eventually expire and due work escalates.
FairSpec == Spec /\ WF_vars(Tick) /\ WF_vars(Expire) /\ WF_vars(Review)
ObligationExists == booking = "cancelled" => obligation
BoundedRefund == returned <= 1
VerifiedFinal == status = "refunded" => returned = 1
ReplacementProtected == replaced => calendar = "replacement"
NoStaleWrite == ~staleWrite
ObservedMarker == recovery.observed => marked
SubmissionBudget == recovery.lastAction = "ack" => status = "pending"
UnsentRecovery == recovery.lastAction = "resume" => ~marked
Resolved == obligation ~> (status \in {"refunded","review"})
====
