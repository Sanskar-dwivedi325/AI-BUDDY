# AI Buddy — first Codex prompt

Extract the complete handoff ZIP into a new project folder. Open that folder in Codex, sign in, and start with the following prompt. The ZIP includes AGENTS.md at the root and the four reference PDFs under docs/reference. Do not create the website in a single unreviewed pass.

## Copy and paste into Codex

You are the senior full-stack engineer implementing AI Buddy, a production-ready browser-based LMS. Read the repository's AGENTS.md. Inspect all four PDFs under docs/reference and SCREEN_REGISTER.csv. If PDF visual content is not readable directly, render the pages to PNG and inspect them in manageable role-specific groups. Begin with the approved dashboard pages 12, 48 and 90. Use their layout, typography, colors and components as the visual source of truth. The remaining screens specify all routes and business states. Do not redesign the UI, create a marketing website or mobile app, introduce batches, or change the AI Buddy logo/name.

The required backend is Java with Spring Boot and MySQL. Use the architecture and implementation guide for the proposed supporting stack and security controls; verify compatible versions. Implement student self-registration and course enrollment; admin-created teacher accounts and assignment to courses; teacher-uploaded video lessons; Zoom live lecture scheduling, joining, recording processing and publication; Excel attendance import with review and atomic publication, authorized live refresh; assessments, progress, certificates, discussion, messaging, reports, notifications and AI assistant as documented. Optional payment screens stay disabled by default.

FIRST TASK ONLY: perform read-only discovery. Create no application code yet. Return a proposed page-by-page coverage matrix with PDF page, route, role, components, data/API, permissions, loading/empty/error/success states and test cases. Summarize the architecture, relational schema and phased development plan. Highlight contradictions, unknown credentials/provider choices, optional features, and implementation assumptions. Identify acceptance criteria per phase. Propose the repository structure and commands for verification. Stop and wait for my approval before making changes, installing dependencies, committing, pushing or deploying.

After approval, complete each phase from 04_AI_Buddy_Codex_Guide.pdf in order. Provide test evidence and UI screenshot comparisons, and stop at each approval gate. Deployment is a separate final phase; never assume production credentials or provision resources automatically.
