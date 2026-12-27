---- MODULE ExceptionalCaptureRecovery ----
CONSTANTS RecordCaptureHintOnReplay, RecoverUnknownOrder, RecheckReference
VARIABLES storedOrder, references, hint, phase, replayed, operatorRequested, retrieved, verified
vars == <<storedOrder, references, hint, phase, replayed, operatorRequested, retrieved, verified>>

\* Begin with either a failed booking containing an event missing its capture hint,
\* or a reviewed creation whose response was lost.
Init == /\ references = {"original"}
    /\ \/ /\ storedOrder = TRUE /\ hint = FALSE /\ phase = "idle"
       \/ /\ storedOrder = FALSE /\ hint = TRUE /\ phase = "reviewed"
    /\ replayed = FALSE /\ operatorRequested = FALSE
    /\ retrieved = "none" /\ verified = FALSE

Replay == /\ phase = "idle" /\ ~replayed
    /\ replayed' = TRUE
    /\ hint' = RecordCaptureHintOnReplay
    /\ phase' = (IF RecordCaptureHintOnReplay THEN "queued" ELSE phase)
    /\ UNCHANGED <<storedOrder, references, operatorRequested, retrieved, verified>>

Operator == /\ phase = "reviewed" /\ ~operatorRequested
    /\ (storedOrder \/ references = {"original"})
    /\ operatorRequested' = TRUE
    /\ phase' = (IF storedOrder \/ RecoverUnknownOrder THEN "queued" ELSE phase)
    /\ UNCHANGED <<storedOrder, references, hint, replayed, retrieved, verified>>

Conflict == /\ phase \in {"reviewed", "queued", "retrieved"}
    /\ references' = references \cup {"conflicting"}
    /\ UNCHANGED <<storedOrder, hint, phase, replayed, operatorRequested, retrieved, verified>>

Retrieve == /\ phase = "queued"
    /\ (IF storedOrder \/ references = {"original"}
       THEN /\ retrieved' = "original" /\ phase' = "retrieved"
            /\ verified' \in BOOLEAN
       ELSE /\ phase' = "blocked" /\ UNCHANGED <<retrieved, verified>>)
    /\ UNCHANGED <<storedOrder, references, hint, replayed, operatorRequested>>

Resolve == /\ phase = "retrieved"
    /\ phase' = (IF verified /\ (storedOrder \/ references = {retrieved} \/ ~RecheckReference)
                THEN "compensated" ELSE "blocked")
    /\ UNCHANGED <<storedOrder, references, hint, replayed, operatorRequested, retrieved, verified>>

Next == Replay \/ Operator \/ Conflict \/ Retrieve \/ Resolve \/ UNCHANGED vars
Spec == Init /\ [][Next]_vars

ReplayQueues == replayed => hint /\ phase # "idle"
OperatorQueues == operatorRequested => phase # "reviewed"
VerifiedRecovery == phase = "compensated" => verified /\ retrieved = "original"
UnambiguousRecovery == phase = "compensated" => storedOrder \/ references = {retrieved}
====
