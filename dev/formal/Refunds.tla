---- MODULE Refunds ----
EXTENDS Naturals
CONSTANTS DurableObligation, SingleSubmit, VerifyEvidence, ProtectReplacement
VARIABLES booking, obligation, cutoff, calendar, sent, returned, evidence, status, replaced
vars == <<booking, obligation, cutoff, calendar, sent, returned, evidence, status, replaced>>
Init == booking = "confirmed" /\ obligation = FALSE /\ cutoff = FALSE
    /\ calendar = "original" /\ sent = FALSE /\ returned = 0 /\ evidence = FALSE /\ status = "none" /\ replaced = FALSE
Cancel == /\ booking = "confirmed" /\ ~cutoff
    /\ booking' = "cancelled" /\ calendar' = "none"
    /\ obligation' = DurableObligation /\ status' = "pending"
    /\ UNCHANGED <<cutoff, sent, returned, evidence, replaced>>
Submit == /\ obligation /\ status = "pending" /\ (~sent \/ ~SingleSubmit)
    /\ returned < 2 /\ sent' = TRUE /\ returned' = returned + 1
    /\ UNCHANGED <<booking, obligation, cutoff, calendar, evidence, status, replaced>>
Retrieve == /\ sent /\ returned = 1 /\ evidence' = TRUE
    /\ UNCHANGED <<booking, obligation, cutoff, calendar, sent, returned, status, replaced>>
Finish == /\ status = "pending" /\ (evidence \/ ~VerifyEvidence)
    /\ status' = "refunded"
    /\ calendar' = (IF ProtectReplacement THEN calendar ELSE "none")
    /\ UNCHANGED <<booking, obligation, cutoff, sent, returned, evidence, replaced>>
Review == /\ obligation /\ status = "pending" /\ status' = "review"
    /\ UNCHANGED <<booking, obligation, cutoff, calendar, sent, returned, evidence, replaced>>
Next == Cancel \/ Submit \/ Retrieve \/ Finish \/ Review
    \/ (cutoff' = TRUE /\ UNCHANGED <<booking, obligation, calendar, sent, returned, evidence, status, replaced>>)
    \/ (calendar = "none" /\ calendar' = "replacement" /\ replaced' = TRUE
        /\ UNCHANGED <<booking, obligation, cutoff, sent, returned, evidence, status>>)
Spec == Init /\ [][Next]_vars
FairSpec == Spec /\ WF_vars(Finish \/ Review)
ObligationExists == booking = "cancelled" => obligation
BoundedRefund == returned <= 1
VerifiedFinal == status = "refunded" => evidence
ReplacementProtected == replaced => calendar = "replacement"
Resolved == obligation ~> (status \in {"refunded","review"})
====
