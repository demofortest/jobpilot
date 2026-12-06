package dev.jobpilot;

import java.util.regex.Pattern;

record ExperienceRange(double min, double max) {
    private static final String TERM = "(\\d{1,2}(?:\\.\\d+)?)";
    private static final Pattern RANGE = Pattern.compile(
        "(?i)(?<![\\d.])" + TERM + "\\s*(?:[-–—]|to)\\s*" + TERM + "\\s*\\+?\\s*(?:years?|yrs?|yoe)\\b");
    private static final Pattern SINGLE = Pattern.compile(
        "(?i)(?<![\\d.])" + TERM + "\\s*\\+?\\s*(?:years?|yrs?|yoe)\\b");
    private static final Pattern CONTEXT = Pattern.compile(
        "(?i)\\b(?:experience|professional|work history|commercial development|yoe)\\b");
    private static final Pattern OVERALL = Pattern.compile(
        "(?i)\\b(?:overall|total|professional|relevant|industry|work experience)\\b");
    private static final Pattern NON_REQUIREMENT = Pattern.compile(
        "(?i)\\b(?:anniversary|vacation|parental|founded|benefits?|been around)\\b");
    private static final Pattern UPPER = Pattern.compile("(?i)(?:up to|at most|no more than|maximum)\\s*$");

    static ExperienceRange from(String text) {
        ExperienceRange best = null;
        int bestPriority = 0;
        String[] lines = text.split("\\R");
        for (int index = 0; index < lines.length; index++) {
            String line = numbers(lines[index]);
            if (!CONTEXT.matcher(line).find() && index > 0
                && lines[index - 1].matches("(?i)\\s*(?:minimum |required |professional |work )?(?:experience(?: required| requirements?)?|qualifications|requirements)\\s*:?\\s*")) {
                line = "Experience " + line;
            }
            if (!CONTEXT.matcher(line).find() || NON_REQUIREMENT.matcher(line).find() || line.length() > 600) continue;
            var span = RANGE.matcher(line);
            var single = SINGLE.matcher(line);
            ExperienceRange candidate;
            int priority = OVERALL.matcher(line).find() ? 4 : 2;
            if (line.matches("(?is).*\\b(?:preferred|nice to have|bonus)\\b.*")) priority -= 2;
            if (span.find()) {
                candidate = new ExperienceRange(Double.parseDouble(span.group(1)), Double.parseDouble(span.group(2)));
                priority++;
            } else if (single.find()) {
                double years = Double.parseDouble(single.group(1));
                candidate = UPPER.matcher(line.substring(0, single.start())).find()
                    ? new ExperienceRange(0, years) : new ExperienceRange(years, Double.POSITIVE_INFINITY);
            } else continue;
            if (candidate.max >= candidate.min && priority > bestPriority) {
                best = candidate;
                bestPriority = priority;
            }
        }
        return best;
    }

    private static final String[] WORDS = {"zero", "one", "two", "three", "four", "five", "six",
        "seven", "eight", "nine", "ten", "eleven", "twelve"};

    static String numbers(String line) {
        if (!line.matches("(?is).*\\b(?:years?|yrs?|yoe)\\b.*")) return line;
        for (int index = 0; index < WORDS.length; index++) {
            line = line.replaceAll("(?i)\\b" + WORDS[index] + "\\b", Integer.toString(index));
        }
        return line;
    }

    boolean includes(double years) {
        return years >= min && years <= max;
    }

    String label() {
        return Double.isInfinite(max) ? number(min) + "+ years" : number(min) + "–" + number(max) + " years";
    }

    private String number(double value) {
        return value == Math.rint(value) ? Integer.toString((int) value) : Double.toString(value);
    }
}
