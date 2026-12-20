---- MODULE ListingPhotos ----
EXTENDS Naturals, FiniteSets
CONSTANTS LockDraft, KeepTombstones, CheckCapacity
VARIABLES published, decoding, active, deleted, frozen
vars == <<published, decoding, active, deleted, frozen>>
\* Eleven other photos already exist. Two clients race for the final slot.
Ids == {"A","B"}
Init == published = FALSE /\ decoding = {} /\ active = {} /\ deleted = {} /\ frozen = {}
Next ==
    \/ /\ published' = ~published /\ frozen' = active
       /\ UNCHANGED <<decoding, active, deleted>>
    \/ \E i \in Ids :
        \/ /\ ~published /\ decoding' = decoding \cup {i}
           /\ UNCHANGED <<published, active, deleted, frozen>>
        \/ /\ i \in decoding /\ (~LockDraft \/ ~published)
           /\ (~KeepTombstones \/ i \notin deleted)
           /\ (~CheckCapacity \/ Cardinality(active) < 1)
           /\ active' = active \cup {i} /\ decoding' = decoding \ {i}
           /\ UNCHANGED <<published, deleted, frozen>>
        \/ /\ ~published /\ i \in active
           /\ deleted' = deleted \cup {i} /\ active' = active \ {i}
           /\ UNCHANGED <<published, decoding, frozen>>
Spec == Init /\ [][Next]_vars
PublishedStable == published => active = frozen
DeletedStaysDeleted == active \cap deleted = {}
WithinLimit == Cardinality(active) <= 1
====
