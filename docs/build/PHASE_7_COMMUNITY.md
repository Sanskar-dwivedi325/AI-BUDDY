# Phase 7 — community, study assistant, and Help

Payments were expressly excluded. Free enrollment stays unchanged; no billing provider, fees UI, or payment endpoints were added.

## Review workflows

1. **Discussions:** From an enrolled or assigned course, open **Discussions**. Start a thread, reply, or report the thread. An assigned teacher can hide it with a note; admins can review reported text and keep or hide it from **Community reports**. Posts are plain text. Attachment upload and per-reply moderation are not implemented.
2. **Messages and notifications:** A verified student can message active assigned teachers; an assigned teacher can message active enrolled students. Both sides must still have access to the course. **Notifications** shows new private messages and discussion replies, with per-recipient read state.
3. **AI study assistant:** The sidebar opens general **Help**, which does not require enrollment to ask a question. Choosing an enrolled course enables **Course Q&A**, backed by MySQL full-text search on published lesson titles and descriptions. Drafts, deleted lessons, and other courses are not retrieval sources. The UI lists server-generated links to the matched published lessons. Transcripts and document indexing are not implemented.
4. **Not satisfied? Ask a teacher:** The student explicitly confirms what will be shared: the question, assistant reply, and optional note. General Help can choose an enrolled course at this point; a course-grounded question can only be sent to its own course. The server writes one private message and one notification for each **active, currently assigned** teacher. Retries for the same answer do not create extra messages. No active teacher means nothing is sent.

## Providers and privacy

- Without a provider, Help answers common AI Buddy questions from a built-in FAQ, and Course Q&A quotes matching published text. The app labels this a **local assistant reply** and says when general AI is unavailable. It does not invent an answer to an unsupported question.
- For a real provider, the institution must approve its data-sharing and retention terms, then configure the HTTPS Chat Completions URL, model and credential using `AI_BUDDY_ASSISTANT_ENDPOINT`, `AI_BUDDY_ASSISTANT_MODEL`, and `AI_BUDDY_ASSISTANT_API_KEY` in the deployment environment. The default never sends questions off-machine. The configured endpoint gets the question and bounded published excerpts for Course Q&A; Help sends no course excerpts. The model has no tools, administrative actions, or private record access.
- The database stores each student's question, answer, source links and handoff status so a retry can be checked. Decide institutional retention and course-material provider eligibility before enabling external AI. No real provider was provisioned.
- In-app notifications are written in the same transaction as messages. The optional `local,communication-email` profile drains the durable mail outbox into Mailpit; it sends only a generic notice to active authorized recipients. No real email or SMS was sent or configured. External delivery is deliberately a separate explicit profile.

## API inventory

All paths use `/api/v1`. Session and CSRF rules remain in force. Course routes require the current enrollment or assignment; private messages require both participants in the same course.

| Area | Routes |
| --- | --- |
| Discussions | `/{student,teacher}/courses/{course}/discussions`, `…/{thread}`, `…/replies`, `…/report`; teacher `…/hide`; admin `/admin/community/reports` and `…/{id}/decision` |
| Messaging | `/{student,teacher}/courses/{course}/message-contacts` and `…/messages/{peer}` |
| Notifications | `GET /notifications` and `POST /notifications/{id}/read` |
| Assistant | `POST /student/assistant/questions` with mode `HELP` or `COURSE`; `POST /student/assistant/questions/{id}/escalate` with selected course and note |

Pagination applies to discussions, replies, contacts, conversations, reports and notifications. General Help, assistant escalation, sending messages and reports are rate-limited. Phase 8 and deployment are not part of this handoff.

## Verification — 2026-12-09

- Maven verified **15 backend integration tests** against local and disposable MySQL. V13 upgraded the local V12 schema and applied on a clean database. The Phase 7 test covered course/role isolation, thread reply and moderation, private messages, plain general Help, published-only lesson citations, handoff ownership, one-time teacher notification and recipient-only mark-as-read.
- Frontend lint, type check, production build and **8 unit tests** passed. A headless Edge check with fixtures verified general Help without course selection, that the handoff stays unsent without confirmation, and that selecting a course and confirming sends exactly one request.
- Compared the study assistant to page 40 of the approved screen book. [1600-wide capture](../../.local/phase7-visual/study-help-1600x1000.png) and [1440-wide capture](../../.local/phase7-visual/study-help-1440x900.png) were taken at 1600×1000 and 1440×900 viewports. The layout adds a Help form and explicit teacher handoff; it is not a pixel-for-pixel copy of the original chat mockup. Captures use fictional content and stay local.
- The updated API and UI returned readiness UP locally. Real AI provider calls, external mail and hosted CI were not run as part of this local check.
