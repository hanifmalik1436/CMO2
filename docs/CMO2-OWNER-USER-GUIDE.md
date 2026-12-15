# CMO² Owner User Guide

**Single-Tenant / Owner-Facing Guide**

## Before you start

CMO² is the agency owner's private marketing console. Customers do not log in to CMO².

The usual workflow is:

1. Connect or add a GHL sub-account.
2. Configure the Company and approved brand canon.
3. Sync GHL figures.
4. Generate drafts or run a strategy loop.
5. Review everything in Approvals.
6. Approve and schedule publishable posts in GHL.
7. Let the Strange Loop record its Close and start the next cycle.

## Security first

An Anthropic API key was found in local application configuration. Treat it as exposed.

1. Revoke and rotate the key in the Anthropic console.
2. Remove the key from `application.properties`.
3. Set `CMO2_AI_API_KEY` or the project-specific Anthropic environment variable.
4. Never commit `.env`, `application.properties`, private keys or customer credentials.

Restart the backend after changing environment variables.

## 1. Set up the Company

Open **Customers** or **Companies** and select or create the customer.

Complete:

- Company name
- Industry
- Website
- Timezone
- Brand voice
- Offer
- Audience
- Topics never to mention
- Owner notes

The timezone controls KPI day boundaries and scheduled loop timing.

## 2. Build the approved brand canon

Open the customer detail page and create an approved canon containing:

- What the business does
- Ideal customer
- Core offer and pricing rules
- Positioning and personality
- Approved phrases
- Claims that may be made
- Claims requiring evidence
- Banned topics
- Industry or compliance restrictions
- Competitor names to avoid

Only the approved canon should be considered the company's stable identity.

If the canon is not approved, draft quality may be inconsistent. Revisit it after major changes to the offer, audience or brand.

## 3. Connect and sync GoHighLevel

Open **Integrations** and connect GoHighLevel for the Company.

Single-subaccount mode:

- Connect the selected sub-account.
- Use the GHL location/sub-account ID.
- Test the connection.
- Run **Sync now**.

Agency mode:

- Connect the agency once.
- List sub-accounts.
- Enable one sub-account as a Company.
- The sub-account becomes the target for all company-scoped GHL operations.

After sync, check:

- Leads
- Pipeline or opportunities
- Revenue when available
- Appointments
- Conversion and CTR
- CPL or ROAS
- Sync health and last sync time

GHL social accounts must also be connected inside GHL. CMO² reads them before publishing.

## 4. AI Asset Generator

Use **AI Asset Generator** for a one-off piece of content.

Steps:

1. Select the customer.
2. Choose an asset type.
3. Add a concise brief.
4. Click Generate.
5. Review the English and Spanish versions.
6. Open Approvals.
7. Edit and approve or reject.

Available asset categories include:

- Email sequences
- Ebooks
- Blog posts
- Social media
- Landing pages
- SMS campaigns
- Chatbot scripts

Internally, the generator:

- Loads the approved brand identity.
- Uses the selected customer context.
- Generates an English draft.
- Optionally translates it to Spanish.
- Creates separate assets in `PENDING_APPROVAL`.
- Records token use and the AI call.

Best practice:

- Use a specific brief.
- Mention audience, offer, format and call to action.
- Do not ask AI to invent prices, testimonials or results.
- Always review the draft before approval.

## 5. Content Studio

Use **Content Studio** when you already have source material or want a batch of formats.

### Studio tab

Add a source using:

- Paste text
- Blank canvas
- Public URL
- TXT/PDF/DOCX file
- Audio/video file
- Browser recording
- Keyword/SEO brief
- Comments or reactions

Related inputs added in one session become a resource bundle.

Files are stored locally in V1. Configure the storage root and limits through environment variables.

### Content Library

Open **Content Library** to:

- Search bundles
- Check processing status
- Retry failed resources
- Open one source
- Delete a bundle

Failed resources do not invalidate the rest of the bundle.

### Idea analysis

Open a resource bundle and click **Generate ideas** or **Re-generate ideas**.

CMO² produces source-grounded ideas that include:

- Idea type
- Headline-style title
- Summary
- Opening hooks
- Supporting quote
- Viral-potential estimate
- Evidence
- Risk note
- Optional live-research indication

The viral-potential score is an estimate, not a guaranteed outcome.

### Content generator

Click **Create it** on an idea to open the format generator.

Select:

- Platform
- Format
- Draft count
- Spanish translation

The batch creates format-specific drafts such as:

- X post
- LinkedIn post
- Facebook post
- Instagram caption
- Google Business update
- Carousels
- Scripts
- Articles
- Newsletters

Every result goes to Approvals; generation does not publish anything directly.

## 6. AI Strategist Council

Use **AI Strategists** for strategy, diagnosis and planning conversations.

Steps:

1. Select the customer.
2. Select an agent.
3. Ask a focused question.
4. Review the conversation.
5. Click **Produce deliverables**.
6. Review the deliverables.
7. Approve the applicable review gate.

The council covers four phases:

1. Insights and brand
2. Distribution
3. Big media and content
4. Sales and operations

A strategist session does not publish content. Approved deliverables can be used as context by the next Strange Loop Stage 1 innovation plan.

## 7. Approvals

Every draft starts in `PENDING_APPROVAL`.

In **Approvals**:

1. Review text and language.
2. Edit the draft if needed.
3. Approve or reject it.
4. For approved drafts, open the Approved tab.
5. Select GHL social accounts.
6. Choose a future schedule time.
7. Add HTTPS media URLs if required.
8. Click **Schedule in GoHighLevel**.

Nothing client-facing leaves CMO² automatically.

Publishable formats include supported single posts. Threads, carousels, scripts and articles may show a Copy Text action because GHL cannot schedule all formats directly.

## 8. Publishing behavior

CMO² schedules approved posts in GHL Social Planner. It does not instantly publish or retry POST operations.

With media:

- `media` contains URL and type objects.

Without media:

- `media` is sent as an empty array.

The destination must be:

- A valid GHL social account
- Not expired
- Matched to the format when a matching account exists

After scheduling:

- Check GHL Social Planner → Scheduled Posts.
- CMO² shows ACCEPTED, FAILED or UNCONFIRMED.
- UNCONFIRMED means GHL did not confirm the POST response.
- Do not retry automatically if the post may already exist.
- Check GHL first, then confirm retry if needed.

## 9. Strange Loop OS

The Strange Loop is the recurring learning and improvement engine.

For a manual run:

1. Select the customer.
2. Open **Strange Loop OS**.
3. Click **Run Cycle**.
4. Watch all five stages.

Stages:

1. Innovation — plan objectives and create drafts.
2. Learning — compare KPIs and hypotheses.
3. Documentation — write the Close and update workspace tools.
4. Reporting — identify gaps.
5. Optimization — propose experiments.

It starts by loading the previous cycle record and owner edits from connected tools.

Set a cadence for:

- Daily
- Weekly
- Monthly
- Off

Use **Customer Detail → Schedule** or the Customers list for schedules.

If a cycle is interrupted, the runner resumes at the first unfinished stage.

## 10. Workspace tools

In **Settings → Workspace tools**, owner/admin users can connect:

- Notion
- Confluence
- Linear
- Slack

Every tool is tenant-level. CMO² creates or points to company-specific pages or projects.

For Slack, the current integration is a webhook. It can post summaries but cannot create channels or invite users.

## 11. Best weekly operating routine

1. Sync GHL.
2. Check profile and approved canon.
3. Review the customer dashboard.
4. Review previous cycle results.
5. Review pending approvals.
6. Use Strategists for major decisions.
7. Use Content Studio for source-driven campaigns.
8. Use Asset Generator for quick assets.
9. Approve and schedule selected posts.
10. Review Linear tasks and Notion/Confluence changes.
11. Run or schedule the Strange Loop.
12. Do not publish unapproved content.

## 12. Recommended limits

Start conservatively:

- Weekly loop
- 1–3 pending drafts
- 1–2 AI experiments at a time
- 1 main customer campaign
- 5–8 content formats at first
- No automatic custom-value changes
- Review every GHL post schedule

Increase frequency only after approval and publishing become reliable.

## 13. Common issues

### No social accounts shown

Check:

- GHL account connection exists
- Facebook or Instagram is connected in GHL
- Social account is not expired
- The GHL app has `socialplanner/account.readonly`
- The sub-account location ID is correct

### GHL returns 422

Check:

- `media` is an array
- Text-only posts use `media: []`
- HTTPS media URLs are publicly reachable
- The selected account supports the format

### GHL refuses a post

Check:

- `socialplanner/post.write`
- `users.readonly`
- The sub-account user exists
- Approval reference exists
- Schedule time is at least one minute ahead

### AI provider error

Check:

- API key is configured
- Provider route is valid
- Monthly budget is not exhausted
- Company budget is not exhausted
- Provider model name is valid

### No approved drafts

Check:

- Approval status
- That a Strategist gate was approved if required
- That the loop has generated drafts
- AI availability and pending-draft limits

### No figures

Check:

- GHL connection is live
- Location ID is linked
- Sync scope is enabled
- Last sync health
- GHL account permissions

## 14. Role model

- OWNER: full control
- ADMIN: customer and publishing operations
- STRATEGIST: sessions, analysis and generation
- ANALYST: read/analysis access
- VIEWER: read-only access

UI role visibility is convenience; service-layer authorization and tenant checks enforce access.

## 15. Internal data flow

```text
GHL sub-account
  -> Company / customer profile
  -> GHL sync -> KPI figures
  -> Canon + profile + figures + cycle memory
  -> AI task
  -> Asset or strategy output
  -> PENDING_APPROVAL
  -> Owner edit / approve / reject
  -> GHL Social Planner schedule
  -> Deployment status / cycle Close
```

The database is the source of truth. Notion and Confluence are mirrors. GHL social accounts remain controlled inside GHL and are never exposed as owner credentials to customers.
