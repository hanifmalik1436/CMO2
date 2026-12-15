package com.cmo2.ai.provider;

/** Demo Avatar Lab sections, so the lab works end to end without an AI key. */
final class StubAvatarWriter {

    private StubAvatarWriter() {}

    static String section(String step, String userPrompt) {
        String quote = firstReview(userPrompt);
        return switch (step) {
            case "AVATAR" -> """
                    ### Core desire
                    To feel sure they chose well, without becoming an expert first.

                    ### Demographics
                    - **Name:** Alex (demo)
                    - **Age range:** 35 to 50 (estimate)
                    - **Income:** Middle income (estimate)

                    ### Motivation
                    - **Current situation:** Has compared several options and still isn't sure.
                    - **Desired outcome:** A clear price, a clear date and someone who calls back.
                    - **What didn't work:** Doing it alone and choosing the cheapest quote.
                    """.strip();
            case "MARKET" -> """
                    ### What they believe
                    - Most companies sound the same until something goes wrong.

                    ### Objections
                    - "What will it really cost?"
                    - "Will anyone answer after I've paid?"

                    ### Words they use
                    - "%s"
                    """.formatted(quote).strip();
            case "PAINS" -> """
                    ### Top pains
                    - **Being left waiting.** "%s"
                    - **Surprise costs** that appear late.

                    ### Top desires
                    - **Straight answers** in plain English.
                    - **Peace of mind** once it's done.
                    """.formatted(quote).strip();
            default -> """
                    ### 7:00 am
                    Checks messages over coffee. Still no reply to yesterday's enquiry.

                    ### 12:30 pm
                    Reads reviews on a phone at lunch and saves two companies.

                    ### 9:00 pm
                    Talks it over at home and puts off the decision again.

                    ### Best moments to reach them
                    - **Lunch, Facebook:** a short customer question, answered plainly.
                    - **Evening, email:** what happens next, step by step.
                    """.strip();
        };
    }

    /** A demo merge that shows the shape of a real one: shared findings first, with how many sources agree. */
    static String master(String step, String userPrompt) {
        long n = userPrompt.lines().filter(l -> l.startsWith("DATA: Source ")).count();
        String all = n + " of " + n + " sources";
        return switch (step) {
            case "AVATAR" -> """
                    ### Core desire
                    To feel sure they chose well, without becoming an expert first (%s).

                    ### Demographics
                    - **Name:** Alex (demo)
                    - **Age range:** 35 to 55 (estimate)

                    ### Where the sources differ
                    - One source leans towards first-time buyers (1 source).
                    """.formatted(all).strip();
            case "MARKET" -> """
                    ### Objections
                    - "What will it really cost?" (%s)
                    - "Will anyone answer after I've paid?" (%s)
                    """.formatted(all, all).strip();
            case "PAINS" -> """
                    ### Top pains
                    - **Being left waiting** (%s)
                    - **Surprise costs** (%s)

                    ### Top desires
                    - **Straight answers** in plain English (%s)
                    """.formatted(all, all, all).strip();
            default -> """
                    ### 12:30 pm
                    Reads reviews at lunch and saves two companies (%s).

                    ### Best moments to reach them
                    - **Lunch, Facebook:** a short customer question, answered plainly.
                    """.formatted(all).strip();
        };
    }

    /** The first line of the reviews, shortened: a real quote, even in the demo. */
    private static String firstReview(String userPrompt) {
        String line = userPrompt.lines().skip(1).map(String::strip).filter(l -> !l.isEmpty()).findFirst().orElse("No reviews");
        return line.length() <= 140 ? line : line.substring(0, 140);
    }
}
