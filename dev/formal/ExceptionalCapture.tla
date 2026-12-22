---- MODULE ExceptionalCapture ----
CONSTANTS RequireEvidence, DurableRefund, ProtectReplacement
VARIABLES booking, calendar, capture, observed, obligation, replacement, compensated
vars == <<booking, calendar, capture, observed, obligation, replacement, compensated>>
Init == /\ booking = "held" /\ calendar = "original" /\ capture = FALSE
    /\ observed = "none" /\ obligation = FALSE /\ replacement = FALSE /\ compensated = FALSE
Accept == /\ booking = "held" /\ calendar = "original" /\ ~capture
    /\ booking' = "accepted"
    /\ UNCHANGED <<calendar, capture, observed, obligation, replacement, compensated>>
LoseInventory == /\ booking \in {"held", "accepted"} /\ calendar = "original"
    /\ calendar' = "none"
    /\ UNCHANGED <<booking, capture, observed, obligation, replacement, compensated>>
Fail == /\ booking \in {"held", "accepted"} /\ ~capture
    /\ booking' = "failed" /\ calendar' = (IF calendar = "original" THEN "none" ELSE calendar)
    /\ UNCHANGED <<capture, observed, obligation, replacement, compensated>>
Replace == /\ calendar = "none"
    /\ calendar' = "replacement" /\ replacement' = TRUE
    /\ UNCHANGED <<booking, capture, observed, obligation, compensated>>
Capture == /\ ~capture /\ booking # "confirmed"
    /\ capture' = TRUE
    /\ UNCHANGED <<booking, calendar, observed, obligation, replacement, compensated>>
Observe == /\ capture /\ observed' = "matching"
    /\ UNCHANGED <<booking, calendar, capture, obligation, replacement, compensated>>
Hint == /\ observed # "matching" /\ observed' = "hint"
    /\ UNCHANGED <<booking, calendar, capture, obligation, replacement, compensated>>
Confirm == /\ booking = "accepted" /\ calendar = "original" /\ observed = "matching"
    /\ booking' = "confirmed"
    /\ UNCHANGED <<calendar, capture, observed, obligation, replacement, compensated>>
Compensate == /\ (booking \in {"held", "failed"} \/ (booking = "accepted" /\ calendar # "original"))
    /\ ~obligation /\ (observed = "matching" \/ (~RequireEvidence /\ observed = "hint"))
    /\ booking' = "failed" /\ obligation' = DurableRefund /\ compensated' = TRUE
    /\ calendar' = (IF calendar = "original" \/ ~ProtectReplacement THEN "none" ELSE calendar)
    /\ UNCHANGED <<capture, observed, replacement>>
Next == Accept \/ LoseInventory \/ Fail \/ Replace \/ Capture \/ Observe \/ Hint \/ Confirm \/ Compensate
Spec == Init /\ [][Next]_vars
VerifiedDebt == obligation => capture /\ observed = "matching" /\ booking = "failed"
AtomicDebt == compensated => obligation
ReplacementProtected == replacement => calendar = "replacement"
ConfirmedInventory == booking = "confirmed" => calendar = "original" /\ capture
====
