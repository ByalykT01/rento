---- MODULE Refunds ----
EXTENDS Naturals
CONSTANTS DurableObligation, SingleSubmit, VerifyEvidence, ProtectReplacement, CurrentLease
Workers == {"A", "B"}
VARIABLES booking, obligation, cutoff, calendar, marked, returned, evidence,
          status, replaced, lease, permits, staleWrite
vars == <<booking, obligation, cutoff, calendar, marked, returned, evidence,
          status, replaced, lease, permits, staleWrite>>
Init == booking = "confirmed" /\ obligation = FALSE /\ cutoff = FALSE
    /\ calendar = "original" /\ marked = FALSE /\ returned = 0 /\ evidence = {}
    /\ status = "none" /\ replaced = FALSE /\ lease = "none" /\ permits = {} /\ staleWrite = FALSE
Cancel == /\ booking = "confirmed" /\ ~cutoff
    /\ booking' = "cancelled" /\ calendar' = "none"
    /\ obligation' = DurableObligation /\ status' = "pending"
    /\ UNCHANGED <<cutoff, marked, returned, evidence, replaced, lease, permits, staleWrite>>
Claim(w) == /\ status = "pending" /\ obligation /\ lease = "none"
    /\ lease' = w /\ evidence' = evidence \ {w}
    /\ UNCHANGED <<booking, obligation, cutoff, calendar, marked, returned, status, replaced, permits, staleWrite>>
Expire == /\ lease # "none" /\ lease' = "none"
    /\ UNCHANGED <<booking, obligation, cutoff, calendar, marked, returned, evidence, status, replaced, permits, staleWrite>>
\* Commit the submission marker before permitting one external write.
Mark(w) == /\ status = "pending" /\ lease = w /\ (~marked \/ ~SingleSubmit)
    /\ marked' = TRUE /\ permits' = permits \cup {w}
    /\ UNCHANGED <<booking, obligation, cutoff, calendar, returned, evidence, status, replaced, lease, staleWrite>>
Submit(w) == /\ w \in permits /\ returned < 2
    /\ permits' = permits \ {w} /\ returned' = returned + 1
    /\ UNCHANGED <<booking, obligation, cutoff, calendar, marked, evidence, status, replaced, lease, staleWrite>>
Retrieve(w) == /\ lease = w /\ returned = 1 /\ evidence' = evidence \cup {w}
    /\ UNCHANGED <<booking, obligation, cutoff, calendar, marked, returned, status, replaced, lease, permits, staleWrite>>
Finish(w) == /\ status = "pending" /\ (lease = w \/ ~CurrentLease)
    /\ (w \in evidence \/ ~VerifyEvidence)
    /\ status' = "refunded" /\ lease' = "none"
    /\ calendar' = (IF ProtectReplacement THEN calendar ELSE "none")
    /\ staleWrite' = (lease # w)
    /\ UNCHANGED <<booking, obligation, cutoff, marked, returned, evidence, replaced, permits>>
Review == /\ obligation /\ status = "pending" /\ status' = "review" /\ lease' = "none"
    /\ UNCHANGED <<booking, obligation, cutoff, calendar, marked, returned, evidence, replaced, permits, staleWrite>>
Next == Cancel \/ Expire \/ Review
    \/ \E w \in Workers : Claim(w) \/ Mark(w) \/ Submit(w) \/ Retrieve(w) \/ Finish(w)
    \/ (cutoff' = TRUE /\ UNCHANGED <<booking, obligation, calendar, marked, returned, evidence, status, replaced, lease, permits, staleWrite>>)
    \/ (calendar = "none" /\ calendar' = "replacement" /\ replaced' = TRUE
        /\ UNCHANGED <<booking, obligation, cutoff, marked, returned, evidence, status, lease, permits, staleWrite>>)
Spec == Init /\ [][Next]_vars
\* Fair reconciliation eventually settles or escalates. Provider responses may be lost.
FairSpec == Spec /\ WF_vars(Review \/ (\E w \in Workers : Finish(w)))
ObligationExists == booking = "cancelled" => obligation
BoundedRefund == returned <= 1
VerifiedFinal == status = "refunded" => returned = 1
ReplacementProtected == replaced => calendar = "replacement"
NoStaleWrite == ~staleWrite
Resolved == obligation ~> (status \in {"refunded","review"})
====
