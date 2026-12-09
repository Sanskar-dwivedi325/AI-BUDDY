# Screen coverage

The [screen register](../reference/SCREEN_REGISTER.csv) is the coverage baseline. The discovery matrix assigned a proposed parameterized route, API/data source, permission rule, state behavior, and acceptance case to each of its 126 rows.

## Cumulative baseline through Phase 2

| PDF pages | Role | Phase 1 identity routes | Phase 2 course and shell routes | Core not implemented | Payment disabled |
| --- | --- | ---: | ---: | ---: | ---: |
| 1–11 | Public | 6 | 2 | 3 | 0 |
| 12–47 | Student | 0 | 6 | 26 | 4 |
| 48–89 | Teacher | 0 | 4 | 38 | 0 |
| 90–118 | Admin | 2 | 10 | 15 | 2 |
| 119–126 | Shared | 1 | 0 | 7 | 0 |
| | **Total** | **9** | **22** | **89** | **6** |

Phase 1 covers pages 3–8, the identity portions of pages 91–92, and password change on page 121. Persistent sign-in and a separate “sign out other devices” action are not included. Terms/privacy placeholders are not counted as implemented.

Phase 2 adds pages **1, 2, 12, 13, 14, 15, 16, 44, 48, 49, 50, 51, 90, 93, 94, 95, 96, 97, 98, 99, 100, 101**. These counts reflect Phase 2 route coverage, not every control pictured: the course workspaces do not contain lessons or Zoom content, the roster does not expose progress/attendance or export, and the course editor uses bundled cover options instead of file upload. The admin assignment flow selects a course first. Dashboard slots for later-phase modules contain empty states, not fixtures or inactive links presented as working features. See [Phase 2 verification](PHASE_2_EVIDENCE.md).

Payment pages: 41, 42, 43, 45, 107 and 108. The local status page is a development smoke surface, not a reference screen.

## Phases 3–6: partial route coverage

Several reference screens are combined into course-scoped views. The following marks a supported workflow, not full screen parity:

| Phase | Reference areas | Covered behavior |
| --- | --- | --- |
| 3 | 17, 52–55, 86 | Course lesson list, draft/edit, private upload and processing states, ready-only publication, playback grant and progress. Native processing acceptance remains open. |
| 4 | 18, 20–22, 56–62, 85 | Course-scoped lecture list/scheduling, attendee/host access, recording draft/upload and published playback. No calendar, scheduling edits/cancel, or real Zoom provider acceptance. |
| 5 | 23–25, 64–71, 102 | Lecture-scoped published attendance, fixed-header import, review/exclusion, publication/refresh and correction request/decision. Mapping editor and attachments remain open. |
| 6 | 9, 26–36, 72–80, 105–106 | Assignment/feedback, quiz editor and attempts, raw gradebook/export, completion and certificate issue/verify/download/revoke. No full rubric/weighted grade workflow, quiz question navigation, or full academic reports. |

Use the [Phases 3–6 evidence](PHASES_3_6_EVIDENCE.md) and [implementation handoff](PHASES_3_6_HANDOFF.md) for exact verification, route paths and remaining gates.
