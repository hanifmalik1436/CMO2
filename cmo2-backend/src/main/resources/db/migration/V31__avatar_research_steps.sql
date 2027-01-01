-- Avatar Lab: the market language section becomes the nine market tools of the owner's Avatars OS, each its
-- own step (kept as JSON: step name -> text), and a final customer avatar is written from all thirteen steps.
-- The final avatar is what's saved to the profile. language_text stays for attempts made before this.
ALTER TABLE avatar_runs
    ADD COLUMN research_json LONGTEXT NULL,
    ADD COLUMN final_text LONGTEXT NULL;
