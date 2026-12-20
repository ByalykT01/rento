---- MODULE Conversations ----
EXTENDS Naturals, Sequences
CONSTANTS CheckMember, Deduplicate, MonotoneCursor
VARIABLES messages, cursor, regressed
vars == <<messages, cursor, regressed>>
Members == {"owner","renter"}
Init == messages = <<>> /\ cursor = [u \in Members |-> 0] /\ regressed = FALSE
\* Sequence indices are allocated under the conversation lock.
Send(u, id) ==
    /\ (~CheckMember \/ u \in Members) /\ Len(messages) < 3
    /\ (~Deduplicate \/ \A i \in DOMAIN messages : messages[i] # <<u,id>>)
    /\ messages' = Append(messages, <<u,id>>)
    /\ UNCHANGED <<cursor, regressed>>
Read(u, through) ==
    /\ cursor' = [cursor EXCEPT ![u] = IF MonotoneCursor /\ @ > through THEN @ ELSE through]
    /\ regressed' = (cursor'[u] < cursor[u]) /\ UNCHANGED messages
Next ==
    \/ \E u \in Members \cup {"outsider"}, id \in 1..2 : Send(u,id)
    \/ \E u \in Members, n \in 0..Len(messages) : Read(u,n)
Spec == Init /\ [][Next]_vars
MemberWrites == \A i \in DOMAIN messages : messages[i][1] \in Members
UniqueSend == \A i,j \in DOMAIN messages : messages[i] = messages[j] => i = j
ReadProgress == ~regressed /\ \A u \in Members : cursor[u] \in 0..Len(messages)
====
