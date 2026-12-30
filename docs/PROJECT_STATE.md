# CMO² — Project State

**As of 30 October 2026.** Read this before changing anything. It says what CMO² is *now*, what
is built, what has never been tested against the real services, and how to run it. It doesn't
depend on any chat history.

`CLAUDE.md` holds the rules and patterns for working in the code; this file holds the project's
state. The original plan (a self-serve SaaS with 15 connectors and public sign-up) is kept as
`deprecated-Claude.md` for history only.

---

## 1. What CMO² is now

CMO² is the **agency owner's private console** between the owner's white-labelled
GoHighLevel (GHL) agency and that agency's customers.

- **Customers never log in to CMO².** They see only their own GHL sub-account. Snapshots are
  loaded there by the owner, and customers connect their social media inside GHL.
- **The owner (and an admin partner) run everything in CMO².** They see every sub-account in
  the agency, enable the ones CMO² should manage, and approve everything it writes.
- For each customer, CMO² runs the **Strange Loop** on a daily, weekly or monthly schedule:
  1. **Plans** the cycle with Claude, from the customer's profile, figures and the last cycle's record.
  2. **Drafts** social posts (written and translated EN→ES by OpenAI, or by Claude if there's no
     OpenAI key) and puts them in the **approval queue**.
  3. **Records** the cycle (decisions, tasks done and pending, content, prompts and responses) in
     its database and in the owner's own Notion/Confluence, and keeps a Linear project in step.
  4. **Learns** from the week's figures and **proposes experiments**, chosen only from a fixed list.
  5. **Starts the next cycle** from that record plus anything the owner changed in Notion,
     Confluence or Linear.

Nothing client-facing leaves CMO² without the owner's approval.

---

## 2. Decisions made (and why)

| Topic | Decision |
|---|---|
| Who uses CMO² | Only the owner (OWNER) and a partner (ADMIN). Sign-up is open to the first account only (`CMO2_SELF_REGISTRATION=first-user-only`); everyone else is invited. |
| Data model | **Agency = tenant. Each customer = a Company**, linked 1:1 to a GHL sub-account (`locationId`, unique across all tenants). |
| GHL access | One **GHL Marketplace app** installed on the agency (Agency Pro plan). CMO² mints a per-sub-account token from the agency token (`/oauth/locationToken`). |
| Sub-accounts | Created in GHL by the owner (with the Snapshot). CMO² only lists and links them. Snapshots can't be applied through the API. |
| Records | Written to the **owner's own** Notion / Confluence / Linear / Slack, one page or project per customer. GHL doesn't expose credentials a customer connects inside GHL. |
| Memory | **CMO²'s database is the source of truth**; Notion/Confluence are a readable mirror. The owner's edits there come back as *notes*, always treated as data, never instructions. |
| Publishing | Every draft starts **PENDING_APPROVAL**. Social posts are always *scheduled* in GHL's Social Planner (never posted instantly), and never retried automatically: an unanswered post is "unconfirmed" and needs a person to confirm before retrying. |
| AI | Strategy → Claude (`claude-opus-5-5`). Drafts and translation → OpenAI (`gpt-5`, `gpt-5-mini`) when its key is set, else Claude. All calls go through `AiService` with agency and per-customer budgets, and every call is recorded (kept 180 days). |
| Experiments | AI may only choose: a social post draft, changing one existing GHL custom value, or a suggestion for the owner. Custom value changes **wait for approval by default**, because they can feed live GHL workflows and emails. |
| `gohighlevel-cli` (in this repo) | **Reference only.** Its licence is "private / personal use"; none of its code is in CMO². |
| Email | Single emails are sent through GHL from Approvals (templates, test send, schedule to a tag); sequences are split into single emails first. |

The full approved plan was in a Claude Code plan file outside this repo; its substance is
captured here.

---

## 3. What is built (Phases 0–7 of the October 2026 plan)

All phases are implemented and covered by tests (136 backend tests, all passing on 29 Oct 2026).
"Built" means code and tests, **not** proven against the real services (see §5).

| Phase | What it delivers | Main code |
|---|---|---|
| 0 | GHL-only cleanup: other connectors, public sign-up and old OAuth removed; GHL webhooks verified with Ed25519 | `integrations/`, `_retired_backup_2026-10-27/` (the removed code) |
| 1 | Agency OAuth, list sub-accounts, **Enable** → customer; `GhlGateway` (retries, rate limits, paging); capability registry with risk tiers | `integrations/gohighlevel/`, `…/capability/` |
| 2 | Owner's Notion/Confluence/Linear/Slack connections (encrypted), a page or project per customer, Slack alerts | `docs/` |
| 3 | Real GHL figures (contacts, pipeline, revenue, appointments, unread conversations, social accounts), daily rollups in the customer's timezone, customer profile, **identity block** sent with every AI call | `integrations/gohighlevel/GhlLocationReader`, `analytics/`, `customers/` |
| 4 | Approval queue (edit / approve / reject), scheduling approved posts in GHL Social Planner, no double posts | `assets/` (`ApprovalService`, `Deployer`), `GhlSocialPlanner` |
| 5 | Per-customer schedules in **Quartz** (MySQL, survive restarts), AI call log, per-customer AI budget, **Boot** (load memory + owner's notes) and **Close** (write the cycle record) | `strangeloop/schedule/`, `strangeloop/memory/`, `ai/` |
| 6 | Claude + OpenAI side by side with per-task routing, structured JSON output (`AiService.generateJson`), Stage 1 plans with AI and drafts posts | `ai/`, `strangeloop/stages/Stage1Innovation` |
| 7 | Stage 2 learning records, Stage 4 gaps, Stage 5 experiments (propose → owner decides → measured in a later cycle) | `strangeloop/learning/`, `strangeloop/experiments/`, stages 2/4/5 |
| + | **Brand canon + cached customer context** (19 Nov 2026, drift-control plan step 1): a versioned canon per customer (staff draft, owner/admin approve, history kept); only the approved version reaches the AI, in full, as the first, cached system block of every call. Weekly figures moved out of the identity block into the cycle plan's request. AI call log and budgets count prompt-cache reads (at a tenth) and writes | `customers/service/CustomerCanonService`, `customers/service/CustomerIdentityService`, `ai/AiMessages`, `ai/provider/` |
| + | **Avatar Lab** (5 Dec 2026): paste reviews → four sections written in the background (avatar, market thinking, pains and desires, a day in the life), with real progress. Attempts can be edited, compared, continued after a failure or run again from any section, and tried on a sample post. Saving one to the customer's profile (OWNER/ADMIN) adds it to the identity block, so every AI call for them uses it | `avatars/`, `customers/service/CustomerIdentityService`, `cmo2-frontend/src/features/avatarLab/` |
| + | **Email + eBook publishing** (10 Dec 2026): the Asset Generator writes an **Email** (Subject, Preview, body, Button). Once approved, its panel in Approvals attaches an eBook (the approved eBook as a branded PDF, or an uploaded PDF/image) to the customer's GHL Media, saves the email as a **GHL email template**, sends a **test** to one contact, and **schedules it to every contact with a tag** (one Conversations email each, at most 500, do-not-email contacts skipped, never retried; unconfirmed ones are marked). Scheduled emails can be cancelled until they go out. Approved eBooks download as PDFs. Replaces the unused Copilot `EmailDraft` code. An approved or waiting **Email Sequence** is split into one Email draft per "Email 1", "Email 2"… heading (**Split into emails**), each approved and sent on its own; a sequence can't be published as one piece. Placeholders such as `{FirstName}` become GHL merge fields (`{{contact.first_name}}`); one GHL has no field for (e.g. `{PropertyAddress}`) blocks sending until it's replaced or written as a GHL custom field `{{contact.key}}`. Drafts GHL can't publish (threads, scripts, newsletters…) show **Copy text** instead of a Publish button. |
| + | **Landing pages, blog posts and customer logos** (10 Dec 2026): upload each customer's **logo** on the customer page (stored in their GHL media; used in emails, landing pages and as the default blog image). An approved **Landing Page** has its own panel: preview, **Download .html**, **Copy for a GHL funnel** (a scoped fragment for a custom-code element), **Upload PDF to GHL media** (GHL's media library refuses `.html` files: `INVALID_FILE_TYPE`, seen live on 10 Dec 2026), a **Page link**, and the email steps (GHL template for workflows, test, send to a tag, cancel). The email is a rich version of the page whose button goes to the Page link, otherwise the website. An approved **Blog Post** (Asset Generator, or Content Studio website article) is **published now, scheduled or saved as a GHL draft** in the chosen blog, author and categories, with a checked URL slug; a draft or scheduled post can be published now later. Publish/Deploy refuses both types and points to their panels. | `assets/landing/`, `assets/blog/`, `integrations/gohighlevel/GhlBlog`, `GhlMedia`, `cmo2-frontend/src/features/assets/LandingPanel.tsx`, `BlogPanel.tsx`, `customers/LogoCard.tsx` |
| + | **Translation fallback and clearer AI errors** (14 Dec 2026): a failed Spanish translation no longer loses the English draft. It is saved, the reason is shown in the Asset Generator, and **Translate to Spanish** (`POST /api/assets/{id}/translate`) makes the copy later (also offered in the asset library). OpenAI errors now include OpenAI's own message and the model. The STARTER plan's monthly AI budget is 1,000,000 tokens (was 500,000). | `assets/service/GenerationService`, `ai/provider/OpenAiProvider`, `tenancy/domain/PlanCode` |
| + | **Asset Generator library** (15 Dec 2026): drafts no longer vanish from the preview. The open draft, customer, type and library filters are kept in the page link (`/assets?companyId=…&type=…&asset=…`), so leaving the page or refreshing brings the draft back; with no draft chosen, the preview shows the newest waiting draft of the selected type. The library lists one row per draft (EN + ES together) with date and status, filters by status (Waiting / Approved / Published / Rejected / All) and type, and each row has View, **Open in Approvals** (`/approvals?asset=…` shows just that draft) and **Discard** (rejects a waiting draft and its Spanish copy). Frontend only. | `features/assets/AssetGeneratorPage`, `draftGroups.ts`, `ApprovalsPage` |
| + | **Lower AI token use, same input** (15 Dec 2026): (1) **Avatar Lab** marks the reviews and each section already written as cacheable blocks, so the next section of an attempt (or master) reads them from Claude's prompt cache; (2) **Content Studio** drafts share one system prompt and put the material first, cached, with each format's role and rules after it, so every format and draft in a batch reads the source from the cache; (3) **Spanish on approval**: Asset Generator, Strange Loop and Content Studio drafts (when "Also in Spanish" is ticked) get their Spanish copy when the English draft is approved, translated from the approved text, edits included, so rejected or discarded drafts cost no translation. Translate now still works before approval. `AiRequest.cacheBreaks` cuts the user prompt into blocks whose text joined is exactly the prompt. Unverified live: the real cache-hit rate (check `ai_interactions.cache_read_tokens` after a few Avatar Lab attempts and Studio batches). | `ai/AiMessages`, `ai/provider/AnthropicProvider`, `ai/PromptRegistry`, `assets/service/GenerationService`, `SpanishOnApprovalListener` |
| + | **Batch API, Spanish switch, duplicate warning** (15 Dec 2026): (1) **Scheduled** Strange Loop cycles send Claude strategy calls (Stage 1 plan, Stage 2 learning, Stage 5 optimization) through Anthropic's Message Batches API at about half price; the stage shows *Waiting for the AI* (`WAITING_AI`) and the cycle resumes when the answer arrives (polled every 60 s). Same prompts, same answers stored, so no memory drift. A failed, expired or unsendable batch runs live; manual runs and OpenAI are always live; the token meter is unchanged. `CMO2_LOOP_BATCH_AI=false` turns it off. (2) **Spanish copies** switch per customer (customer page → Profile, default on, audited): when off, no Spanish is written on approval, the generator stops showing "ES on approval / missing" and Content Studio's "Also in Spanish" is off and disabled; *Translate this one anyway* still works. (3) **Duplicate warning** in the Asset Generator: Generate asks first when a waiting draft of the same type was made in the last 24 h (Open it / Generate anyway / Cancel). Unverified live: the batch round trip against the real Anthropic API (the wire format is tested against a local server) and how long batches take in practice. | `ai/AiBatchCalls`, `ai/AiService`, `ai/provider/AnthropicProvider`, `strangeloop/orchestrator/LoopRunner`, `LoopBatchResumer`, `customers/service/CustomerProfileService`, `AssetGeneratorPage` |
| + | **Voice AI agent** (22 Dec 2026): new Asset Generator type below Chatbot Script. The AI writes the agent (name, greeting of at most 190 characters, a spoken call script built from the identity block, a follow-up SMS and when to transfer); after approval the Approvals panel creates or updates the agent in the customer's GHL Voice AI. CMO² wraps the script in fixed **business facts** from the profile and fixed **rules** (AI disclosure, no medical/legal/financial advice, no invented prices, offer a person). Optional call actions: appointment booking (GHL calendar), transfer to a person, follow-up SMS, workflows after the call; CMO² keeps its own actions in step on every push and leaves ones made in GHL alone. No phone number by default (GHL has no on/off switch, so an agent with a number answers real calls); setting one needs an explicit confirmation and marks the asset Published. The ES copy pushes as a Spanish agent. Create is never retried; an unconfirmed one is matched by name before a retry. No migration. Needs the scopes `voice-ai-agents.readonly/.write`, `voice-ai-agent-goals.write`, `phonenumbers.read`, `workflows.readonly`. Unverified live: GHL's response shapes, whether PATCH keeps omitted fields, `/workflows/` paging, and the `v3` header on `/phone-system`; the voice is chosen in the panel (see Voice picker). | `assets/voice/*`, `integrations/gohighlevel/GhlVoice`, `GhlAction` (voice records), `GhlActionExecutor`, `VoiceAgentController`, `VoiceAgentPanel` |
| + | **Voice picker** (22 Dec 2026): the Voice AI agent panel lists GHL's voices for the agent's language (`GET /voice-ai/voices`, recommended first, deprecated ones left out) with GHL's audio sample, or keeps GHL's default. The choice is sent as `voiceId` and remembered; a push without a choice leaves the voice alone. Unverified live: the `/voice-ai/voices` response shape and its `language` filter values. | `GhlVoice.voices`, `GhlAction.ListVoices`, `VoiceAgentPanel` |
| + | **Chat agent (Conversation AI)** (24 Dec 2026): the Chatbot Script type now has a fixed layout (Bot name, Greeting of at most 300 characters, `##` script sections, an `## FAQ` of `###` questions, "Handoff when", "Stop when"; Spanish labels accepted). After approval the Approvals panel creates or updates the agent in the customer's GHL Conversation AI (`/conversation-ai/agents`, v3): CMO² wraps the script in fixed **business facts** and **rules** (AI disclosure, no medical/legal/financial advice, no invented prices, take details before a handover) and sends it as `fullPrompt`, always with every field. Channels: website chat, live chat, FB, IG, SMS, WhatsApp, email (website chat by default). Mode Suggestive by default; Off is saved but not Published; **auto-pilot needs an explicit confirmation**. The FAQ goes to a knowledge base "CMO² FAQ – <agent>" that CMO² keeps in step (changed answers updated, removed questions deleted, hand-added FAQs in it removed); if GHL refuses it, the FAQ goes in the prompt and the push warns. Optional actions kept in step like the voice agent's: appointment booking (or only the link), human handover (assign to a user, tag, task), stop when done, workflows once the contact shares details. Create is never retried; an unconfirmed one is matched by name before a retry. Older free-text chatbot drafts must be regenerated. The chat widget isn't created by API (the public API only makes live-chat/email widgets): the panel says where to pick the agent in GHL. No migration. Needs `conversation-ai.readonly/.write`, `knowledge-bases.readonly/.write`, plus `users.readonly`, `calendars.readonly`, `workflows.readonly`. Unverified live: the response shapes of agent search, knowledge bases and FAQs; whether GHL really prefers `fullPrompt` over personality/goal/instructions; the action `details` GHL accepts in practice; how the widget picks the agent. | `assets/chat/*`, `integrations/gohighlevel/GhlChat`, `GhlAction` (chat records), `GhlActionExecutor`, `ChatAgentController`, `ChatAgentPanel` |
| + | **SMS Campaign** (25 Dec 2026): the SMS Campaign type now has a fixed layout (`Campaign:`, then `## SMS n` / `Send: day N` / `Text:`; Spanish labels accepted), 3–5 texts, plain characters, only `{{first_name}}`, SMS 1 names the business and says how to opt out. CMO² counts each text's length and billed parts in Java (GSM-7 160/153, Unicode 70/67, `{{first_name}}` counted as 9 letters) and refuses more than 10 texts, texts over 320 characters, days going backwards, other placeholders and an SMS 1 without STOP/PARA/BAJA. After approval the Approvals panel writes the texts into the custom values `CMO2 SMS 1…n` and `CMO2 SMS campaign` (Spanish copies: `CMO2 SMS ES …`), creating missing ones (`POST /locations/{id}/customValues`, new capability `CREATE_CUSTOM_VALUE`, reversible) and updating changed ones. The panel gives the recipe for the one GHL workflow that sends whatever is in the slots (tag `cmo2-sms` → Send SMS `{{ custom_values.cmo2_sms_1 }}` → Wait…), with GHL's own field keys when it returns them. Replacing another campaign still within its drip needs confirming; a shorter campaign names the workflow steps to remove; a refused slot is reported and the rest are still pushed (the draft is Published only when every text is in GHL). It warns when the sub-account has no SMS-capable number. CMO² never sends the texts. **ManyChat (optional):** a customer's ManyChat API key is checked and stored encrypted (`V27`, `manychat_connections`; connected from Integrations → + Connect → ManyChat); the panel can write the texts into bot fields `cmo2_sms_1…` (without `{{first_name}}`, as a bot field is one value for everyone) and shows the broadcast steps; the owner sends from ManyChat. Older free-text SMS drafts must be regenerated. Unverified live: GHL's `fieldKey` format in the custom values response, whether a create returns `customValue.id`, the phone-number `capabilities.sms` flag, and whether a ManyChat SMS broadcast can insert a bot field (fallback: the panel's Copy buttons). | `assets/sms/*`, `integrations/manychat/*`, `GhlCustomValues`, `GhlVoice.smsNumbers`, `SmsController`, `SmsPanel`, `ManyChatCard` |
| + | **Lead capture link** (28 Dec 2026): each customer can have a lead capture link (Integrations → Lead capture, `/integrations?companyId=…#lead-capture`; `V28` columns on `customer_profiles`): a **hosted GHL form** chosen from the sub-account's forms or pasted (default), a **ManyChat ref link** (`m.me`, `ig.me`, `manychat.com`), or none. When one is set, SMS campaign drafts put `{{capture_link}}` in SMS 1 or 2 (allowed once); the model never sees the URL. CMO² fills it in on the SMS panel, the GHL custom-value push and the ManyChat push, adding `utm_source=sms&utm_campaign=<campaign slug>` to form links (ManyChat links are used as pasted). Lengths and billed parts are counted with the real link (it usually makes that text two parts). A campaign that uses the link can't be pushed once the link is removed. The card shows recipes: the GHL form (email, phone, SMS consent; optional "Form submitted → tag `cmo2-lead`") and the ManyChat flow (User Input steps → one External Request to a GHL Inbound Webhook workflow → Create/Update Contact + tag; the Inbound Webhook is a premium trigger, about $0.01 per run). Only SMS campaigns use the link so far. Unverified live: that GHL keeps the UTM values in the contact's attribution on a hosted form, ManyChat External Request reaching a GHL Inbound Webhook, and the premium price on the agency's plan. | `customers/service/LeadCaptureService`, `LeadCaptureController`, `integrations/gohighlevel/GhlFormLinks`, `assets/sms/*`, `LeadCaptureCard`, `SmsPanel` |
| + | **ManyChat key moved to Integrations** (30 Dec 2026): the customer's ManyChat API key is managed on the Integrations page instead of the customer page: **+ Connect** offers GoHighLevel or ManyChat (ManyChat shows where to find the key and checks it), and a connected ManyChat account is listed with the other connections (page name, ••••last4, last SMS push; Replace key, Disconnect), so each customer's accounts are in one place; the agency's own tools stay in Settings. The Integrations page keeps the chosen customer in the link (`/integrations?companyId=…`). The Lead capture card moved there too (a Lead capture section below the connections; its "Connect ManyChat" opens + Connect with ManyChat chosen), so the customer page keeps the customer's facts, brand and loop. The SMS panel links to both; `&connect=MANYCHAT` opens + Connect with ManyChat chosen. Frontend only. | `features/integrations/IntegrationsPage`, `ManyChatCard`, `LeadCaptureCard`, `SmsPanel` |
| + | **Approvals: newest first and a type filter** (30 Dec 2026): every Approvals tab lists the newest first (Waiting by when the draft was written; Approved, Published and Rejected by when it was reviewed), with each Spanish copy right after its English draft. A type filter beside the customer picker shows the types in the tab with counts (`/approvals?type=SMS_CAMPAIGN`, kept on reload). The type filter works on the page; the API is unchanged apart from the order. | `assets/service/ApprovalService`, `ApprovalsPage`, `assetTypes.ts` |
| + | **Website** (22 Dec 2026): new Asset Generator type below Voice AI Agent. Six AI calls (one per page: Home, Services, About Us, Contact Us, FAQ, Get started; shared prefix cached, each with the identity block) plus CMO²'s fixed Thank you page and a Privacy Policy *template* (marked not legal advice), saved as one draft split by `=== PAGE: <title> \| <path> ===` lines and editable as text. No Spanish copy. After approval the website panel sets the accent colour and the Contact page's form (one of the sub-account's GHL forms via `GET /forms/`, or a pasted form link), previews every page (scriptless menu), downloads a ZIP (one .html per page + README), and gives a **paste checklist**: each page's GHL path and a scoped block for a GHL website page's custom-code element. Ticking every page marks the asset Published (`AssetPublishedEvent`). GHL has no API to create website or funnel pages, so pasting stays manual. State lives in `asset_deployments.settings_json`; no migration. Needs `forms.readonly`. Unverified live: the form embed URL on white-label domains (`cmo2.ghl.form-embed-base`), the `/forms/` response shape, and how GHL's custom-code element renders the block on phones. | `assets/website/*`, `WebsiteController`, `GhlForms`, `PromptRegistry.forWebsitePage`, `WebsitePanel` |
| + | **Master avatar** (10 Dec 2026): in the Avatar Lab, **Combine** 2–5 finished attempts (e.g. own reviews plus competitors') into one master avatar. Each section puts findings shared by several sources first ("3 of 4 sources") and points out disagreements. The master keeps its own copy of its sources, shows "Built from:" chips and can be saved to the profile like any attempt. |
| + | **Content Studio redesign** (22 Nov 2026, `docs/plans/2026-11-22-content-studio-redesign.md`): three screens (Studio start with a record orb and "bring in a source" dock; Content Library; Advanced Content Generator). New ways in: voice recording and audio files (transcribed by OpenAI, audio never stored), .txt/.md/.pdf/.docx uploads, web links (private-network addresses refused). Every source is searched for ideas in the background; ideas carry a 0–100 hook score and reason, best first. Favourites, last used, drafts generated. 9 more formats (24 in all). Smart Schedule suggests a posting time per publishable draft (one per platform a day, customer's timezone); Approvals pre-fills it, nothing is scheduled before approval | `studio/service/SourceIntake`, `IdeaFinder`, `SourceAnalysisRunner`, `SmartSchedule`, `cmo2-frontend/src/features/studio/` |
| + | **Content Studio** (30 Oct 2026): paste a transcript/notes/article → AI finds ideas (hooks, quote) → pick ideas and formats (15 formats across X, LinkedIn, YouTube, TikTok, Threads, Instagram, Facebook, Google Business, website, Substack) → each format's own agent writes the drafts in the background → all land in Approvals. GHL-supported post formats publish through Social Planner; the rest (threads, carousels, scripts, articles, newsletters) are copy & paste. Max 40 pieces per batch; stops cleanly when the AI budget runs out. With no AI key, demo drafts are built from the real source text | `studio/`, `assets/domain/ContentFormat`, `ai/provider/StubContentWriter` |

**Owner screens (frontend):** Customers, Avatar Lab, the customer page (`/customers/:id`: schedule, last 7
days, learning & experiments, cycle memory, brand canon, profile, "what the AI is told", AI calls), Approvals,
Content Studio, Strange Loop, Integrations, Settings → Workspace tools.

**Older modules still present** (from the original SaaS plan, not part of the owner's story):
AI Strategists (17 agents), Companies page, Billing (CMO²'s own plan), Analytics forecast /
what-if, Alerts, Reports.

**Database:** Flyway migrations `V1`–`V28` in `cmo2-backend/src/main/resources/db/migration/`
(`V14` is Quartz's own schema; `V17` is the Content Studio; `V19` is the brand canon and
cache-token columns; `V20` is the studio library; `V21` is the Avatar Lab; `V22` is unused email drafts, dropped by `V24`; `V23` is master avatars; `V24` is email publishing; `V25` is landing pages, blog posts and logos; `V26` is AI batch calls and the customer's Spanish-copies switch; `V27` is ManyChat connections; `V28` is the lead capture link). The next migration is `V29`.

---

## 4. How to run and test it

Requirements: **Java 17, Maven 3.9+, MySQL 8, Node 20+**. Redis and Mailhog are optional locally
(everything was checked working without them). There is **no `./mvnw`** in this repo; use `mvn`.

**Config:** the backend reads `cmo2-backend/src/main/resources/application.properties`, which is
**git-ignored** because it holds local defaults including test secrets. A fresh clone therefore
can't start the backend until that file exists (see §6). Every setting can also come from an
environment variable; `.env.example` lists them with explanations.

```bash
# Backend tests (H2 in memory; no MySQL or keys needed)
cd cmo2-backend && mvn test            # 136 tests

# Frontend type-check and build (there are no frontend tests yet)
cd cmo2-frontend && npm install && npm run build

# Run locally (uses the MySQL database in application.properties / SPRING_DATASOURCE_*)
cd cmo2-backend && mvn spring-boot:run
cd cmo2-frontend && npm run dev        # http://localhost:5173 — the first sign-up becomes OWNER
```

**Demo with ready-made data:** see `DEMO_RUNBOOK.md` (Spring profile `demo`, its own database,
login `owner@demo.cmo2` / `demo1234`). Checked on 29 Oct 2026: backend and frontend start, and all
14 pages (every menu item plus a customer page) load with no console errors or failed API calls.

**Without keys, everything runs offline:** AI uses a demo provider ("Demo …" text), GHL connections
with a `demo-…` key produce simulated figures, and workspace tools are simply not connected.

---

## 5. What is NOT proven yet (do these before relying on it)

Every external call has been tested only against mocked responses.

| Needs | To prove |
|---|---|
| **GHL Marketplace app + a sandbox sub-account** | Agency install and listing sub-accounts; real figures (revenue units, appointment counting, opportunity search); the first real social post (GHL docs disagree on the `Version` header for Social Planner); listing and changing custom values |
| **Email through GHL** | Built from GHL's published OpenAPI files, not yet run against a live sub-account. Check: the template create response (its id), the media upload response (`url`), that `POST /conversations/messages` accepts `type: Email` without `status`/`subType`, that `scheduledTimestamp` holds the email, and whether GHL adds its own unsubscribe footer. First use: a test send to your own contact. |
| **Blogs, landing pages and logos through GHL** | Built from GHL's OpenAPI files, not run live. Check: the blog create response (`data._id`) and update response (`updatedBlogPost._id`), that `status: SCHEDULED` with `publishedAt` publishes at that time, and the slug check. First use: save a blog post as a **draft** and check it in GHL; send a landing-page test to your own contact. |
| **Content Studio intake** | A real voice recording and an audio file through OpenAI transcription (`whisper-1` by default), and Add From Link on a few real article sites (pages that need JavaScript return little text). |
| **Avatar Lab with real AI** | One attempt from 25+ real reviews: check that quotes are exact, guesses are marked (estimate) and all four sections fit the profile's 25,000 characters (sections over 6,000 are shortened automatically). |
| **Claude and OpenAI keys** | One live cycle. Check the Claude refusal-fallback setting is accepted (turn off with `CMO2_AI_ANTHROPIC_REFUSAL_FALLBACK=false` if not), and that `gpt-5` / `gpt-5-mini` are valid on your OpenAI account. Run one Content Studio batch for a customer with an approved canon: from the second draft on, the AI calls list should show cached tokens (a context below the model's minimum cacheable length is simply not cached). |
| **Your Notion / Confluence / Linear** | One cycle that writes pages and issues, then a second that reads your edits back. |
| **GHL app scopes** | Enable the list in `.env.example` (includes `users.readonly` and `calendars.readonly`). |

---

## 6. Next steps (in order)

1. **Make a fresh clone runnable:** move the secret defaults out of `application.properties` into
   environment variables, then commit the file (or a committed template), so the repo runs without
   a hand-made config. Rotate the Stripe test keys and the old Notion/Linear keys that were used
   during development (they were never committed, but they were shared in chat).
2. **Live verification** (§5) with the GHL sandbox, AI keys and your workspace tools.
3. **Email, blogs and landing pages:** verify them live (§5). If GHL publishes Campaign V2 create/schedule, move sends above 500 contacts to it. If GHL adds an API to create funnel or website pages, push landing pages straight into funnels.
4. **Production basics:** hosting with HTTPS, MySQL backups, error tracking, CI (GitHub Actions
   running `mvn test` and `npm run build`), tests against real MySQL (Testcontainers) instead of H2.
5. **Legal:** data processing agreement, privacy policy and subprocessor list (Anthropic, OpenAI,
   Notion, Linear), since customers' lead data passes through them.
6. **Product gaps:**
   - reports for customers (via GHL)
   - per-customer targets
   - longer windows for measuring experiments
   - GHL webhook handling (currently verified but not acted on)
   - Slack approvals
7. **Small fixes found in the demo check:**
   - a link from Companies to each customer page
   - show the next run in the customer's timezone
   - "UTC" instead of "Z"
   - update the Dashboard's "Getting started" text
   - friendlier Customers page when no GHL app is configured
8. **Install eslint** so `npm run lint` works, then add the first frontend tests.
9. **Plans saved for later** (in `docs/plans/`):
   - `2026-11-19-drift-control-canon-lanes-graph.md`: step 1 done; next are lanes, the drift
     check, the graph view and (later) vector search.
   - `2026-11-04-per-customer-ai-memory.md`: memory block for every AI task, throughput at
     1,000 customers, isolation test, identity drift.
   - `2026-11-12-architecture-review-and-gaps.md`: gaps at 1,000+ customers and a phased plan.

---

## 7. Warnings

- **Don't keep this project in iCloud Drive** (Desktop or Documents with iCloud sync on). The
  original copy lived at `~/Desktop/ETaxLoad_Project/Dream project /1/demo/We Pay Property Taxes`,
  where iCloud repeatedly broke the build:
  - it created "… 2" duplicates of source and build files
  - it restored a file that had been deleted on purpose
  - it rolled `GhlAgencyService.java` back to an old version

  Work only in this folder (`~/Projects/CMO2`) and treat the Desktop copy as stale.
- **Never enable the `demo` Spring profile in production:** it seeds users with a known password.
- **Git:** remote `origin` is `github.com/hanifmalik1436/CMO2`. On 30 Oct 2026 no real keys were
  found in any commit; the only key-like strings are fake tokens inside two test files. Keep
  `application.properties`, `.env` and `_retired_backup_*/` out of commits.

---

## 8. Where things are

| What | Where |
|---|---|
| Backend modules (package-by-feature) | `cmo2-backend/src/main/java/com/cmo2/`: `ai`, `alerts`, `analytics`, `assets`, `auth`, `billing`, `customers`, `docs`, `integrations`, `reports`, `shared`, `strangeloop`, `strategists`, `tenancy` |
| Frontend features | `cmo2-frontend/src/features/` (mirrors the backend modules) |
| All settings, explained | `.env.example` |
| Demo instructions | `DEMO_RUNBOOK.md`, `docker-compose.demo.yml` |
| Email spike | `docs/spikes/2026-10-28-ghl-email-spike.md` |
| Code removed in the GHL-only redesign | `_retired_backup_2026-10-27/` (git-ignored for new files) |
| API docs (when running) | http://localhost:8080/swagger-ui.html |
