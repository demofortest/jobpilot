package dev.jobpilot;

import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

record ResumeProfile(List<String> skills, Double years, List<String> roles, List<String> industries,
                     List<String> education, List<String> certifications) {
    private static final List<String> TERMS = List.of(
        "Spring Boot", "Java", "Angular", "React", "TypeScript", "JavaScript", "Node.js", "Python", "Kotlin",
        "C++", "C#", ".NET", "Go", "Rust", "Django", "Flask", "FastAPI", "PostgreSQL", "MySQL", "MongoDB", "SQL", "Redis", "Kafka",
        "RabbitMQ", "REST APIs", "Microservices", "Docker", "Kubernetes", "AWS", "Azure", "GCP",
        "Terraform", "Jenkins", "JUnit", "Selenium", "Playwright", "Figma", "Adobe Illustrator", "Excel",
        "Power BI", "Tableau", "Apache Spark", "PySpark", "Machine Learning", "LLM", "SOLIDWORKS", "AutoCAD",
        "GST", "Statutory Audit", "Tally", "Ind AS", "IFRS", "Financial Reporting", "Chartered Accountant",
        "Recruiting", "Talent Acquisition", "Payroll", "Triage", "Nursing", "Lesson Planning",
        "Inventory Management", "Demand Planning", "SAP", "Contract Review", "Project Management");
    private record Keyword(String label, Pattern expression) {}
    private static final List<Keyword> KEYWORDS = TERMS.stream().map(label -> new Keyword(label, keyword(label))).toList();
    private static final List<String> ROLE_TERMS = List.of(
        "Backend Engineer", "Software Engineer", "Frontend Engineer", "Full Stack Developer", "Java Developer",
        "QA Engineer", "DevOps Engineer", "Data Engineer", "Data Analyst", "Data Scientist", "Business Analyst",
        "Chartered Accountant", "Accountant", "Product Designer", "UX Designer", "Product Manager", "Project Manager",
        "Recruiter", "Nurse", "Teacher", "Supply Chain Analyst", "Operations Analyst", "Security Engineer");
    private record Evidence(String label, Pattern expression) {}
    private static final List<Evidence> ROLES = ROLE_TERMS.stream()
        .map(label -> new Evidence(label, Pattern.compile("(?i)(?<![\\p{L}\\p{N}])"
            + Pattern.quote(label).replace(" ", "\\E\\s+\\Q") + "(?![\\p{L}\\p{N}])"))).toList();
    private static final List<Evidence> INDUSTRIES = List.of(
        new Evidence("Finance and accounting", Pattern.compile("(?i)\\b(?:finance|financial|accounting|audit|banking|GST|Tally|IFRS|Ind AS)\\b")),
        new Evidence("Healthcare", Pattern.compile("(?i)\\b(?:healthcare|hospital|clinical|nursing|patient|medical)\\b")),
        new Evidence("Education", Pattern.compile("(?i)\\b(?:education|school|teaching|teacher|curriculum|lesson planning)\\b")),
        new Evidence("Supply chain and logistics", Pattern.compile("(?i)\\b(?:supply chain|logistics|inventory|warehouse|demand planning)\\b")),
        new Evidence("Cybersecurity", Pattern.compile("(?i)\\b(?:cybersecurity|information security|identity security|threat protection)\\b")),
        new Evidence("Software and technology", Pattern.compile("(?i)\\b(?:software|technology|SaaS|Spring Boot|Java|Python|Kubernetes|cloud platform)\\b")));
    private static final Pattern EDUCATION_CUE = Pattern.compile("(?i)\\b(?:education|bachelor(?:'s)?|master(?:'s)?|B\\.?Tech|B\\.?E\\.?|BCA|MCA|MBA|Ph\\.?D\\.?|diploma|degree)\\b");
    private static final Pattern CERTIFICATION_CUE = Pattern.compile("(?i)\\b(?:certification|certified|certificate|PMP|AWS Certified|Microsoft Certified|Google Cloud Certified|Scrum Master|CPA)\\b");
    private static final Pattern CONTACT = Pattern.compile(
        "(?i)(?:https?://|www\\.)\\S+|[\\p{L}\\p{N}._%+\\-]+@[\\p{L}\\p{N}.\\-]+");

    private static Pattern keyword(String label) {
        String expression = switch (label) {
            case "Go" -> "(?:Go|(?i:Golang))";
            case "Excel" -> "(?:(?i:Microsoft\\s+Excel)|Excel)";
            case "React" -> "(?:React|(?i:React[. ]?js))";
            case "Spring Boot" -> "(?i:spring[\\s-]*boot)";
            case "Node.js" -> "(?i:node[.\\s-]*js)";
            case "Kubernetes" -> "(?i:kubernetes|k8s)";
            default -> "(?iu:" + Pattern.quote(label).replace(" ", "\\E\\s+\\Q") + ")";
        };
        return Pattern.compile("(?<![\\p{L}\\p{N}_+#])" + expression + "(?![\\p{L}\\p{N}_+#])");
    }

    private static final Pattern STATED = Pattern.compile(
        "(?i)\\b(\\d{1,2}(?:\\.\\d+)?)\\s*\\+?\\s*years?(?:['’])?\\s+(?:(?:of|in)\\s+)?(?:(?:overall|total|relevant|professional|work|industry|hands-on)\\s+)*experience\\b");
    private static final Pattern WORK = Pattern.compile("(?im)^\\s*(?:professional experience|work experience|employment history|experience)\\s*[:]?\\s*$");
    private static final Pattern END_WORK = Pattern.compile("(?im)^\\s*(?:education|academic background|certifications|projects|skills|awards)\\s*[:]?\\s*$");
    private static final String MONTH = "(?:Jan(?:uary)?|Feb(?:ruary)?|Mar(?:ch)?|Apr(?:il)?|May|Jun(?:e)?|Jul(?:y)?|Aug(?:ust)?|Sep(?:tember|t)?|Oct(?:ober)?|Nov(?:ember)?|Dec(?:ember)?)";
    private static final String DATE = "(?:" + MONTH + "\\.?\\s+\\d{4}|(?:0?[1-9]|1[0-2])/\\d{4}|\\d{4})";
    private static final Pattern EMPLOYMENT = Pattern.compile("(?i)\\b(" + DATE + ")\\s*(?:[-–—]|to)\\s*(" + DATE + "|present|current|now)\\b");
    private static final DateTimeFormatter MONTH_YEAR = DateTimeFormatter.ofPattern("MMM uuuu", Locale.ENGLISH);

    static ResumeProfile from(String text) {
        String content = CONTACT.matcher(text).replaceAll(" ");
        var matches = KEYWORDS.stream().filter(keyword -> keyword.expression().matcher(content).find()).toList();
        List<String> skills = matches.stream().sorted(java.util.Comparator.comparingInt(keyword -> {
            var matcher = keyword.expression().matcher(content);
            matcher.find();
            return matcher.start();
        })).limit(10).map(Keyword::label).toList();
        List<String> roles = ROLES.stream().filter(role -> role.expression().matcher(content).find())
            .limit(6).map(Evidence::label).toList();
        List<String> industries = INDUSTRIES.stream().filter(industry -> industry.expression().matcher(content).find())
            .map(Evidence::label).toList();
        return new ResumeProfile(skills, years(text), roles, industries,
            evidenceLines(text, EDUCATION_CUE), evidenceLines(text, CERTIFICATION_CUE));
    }

    private static List<String> evidenceLines(String text, Pattern cue) {
        return text.lines().map(String::strip).filter(line -> cue.matcher(line).find())
            .map(line -> CONTACT.matcher(line).replaceAll(" ").replaceAll("\\s+", " ").strip())
            .filter(line -> !line.isBlank()).distinct().limit(3).map(line -> line.length() <= 200 ? line : line.substring(0, 197).stripTrailing() + "…").toList();
    }

    private static Double years(String text) {
        Double explicit = null;
        for (String source : text.split("\\R")) {
            String line = ExperienceRange.numbers(source);
            var stated = STATED.matcher(line);
            while (stated.find()) {
                double years = Double.parseDouble(stated.group(1));
                if (years > 60) continue;
                if (line.matches("(?i).*\\b(?:overall|total)\\b.*")) return years;
                if (explicit == null && !line.substring(stated.end()).matches("(?i)^\\s+(?:with|using)\\b.*")) {
                    explicit = years;
                }
            }
        }
        if (explicit != null) return explicit;
        var work = WORK.matcher(text);
        if (!work.find()) return null;
        String section = text.substring(work.end());
        var end = END_WORK.matcher(section);
        if (end.find()) section = section.substring(0, end.start());
        var dates = EMPLOYMENT.matcher(section);
        var periods = new ArrayList<long[]>();
        long now = monthIndex(YearMonth.now());
        while (dates.find()) {
            long start = monthIndex(parse(dates.group(1)));
            String endDate = dates.group(2);
            long finish = endDate.codePoints().anyMatch(Character::isDigit) ? monthIndex(parse(endDate)) : now;
            if (start <= finish && finish <= now && now - start <= 720) periods.add(new long[] {start, finish + 1});
        }
        if (periods.isEmpty()) return null;
        periods.sort(java.util.Comparator.comparingLong(period -> period[0]));
        long months = 0;
        long from = periods.getFirst()[0];
        long to = from;
        for (long[] period : periods) {
            if (period[0] > to) {
                months += to - from;
                from = period[0];
            }
            to = Math.max(to, period[1]);
        }
        months += to - from;
        return Math.floor(months / 6.0) / 2;
    }

    private static YearMonth parse(String text) {
        if (text.matches("\\d{4}")) return YearMonth.of(Integer.parseInt(text), 1);
        if (text.contains("/")) {
            String[] fields = text.split("/");
            return YearMonth.of(Integer.parseInt(fields[1]), Integer.parseInt(fields[0]));
        }
        String month = text.substring(0, 3);
        return YearMonth.parse(month.substring(0, 1).toUpperCase(Locale.ROOT)
            + month.substring(1).toLowerCase(Locale.ROOT) + " " + text.substring(text.length() - 4), MONTH_YEAR);
    }

    private static long monthIndex(YearMonth date) {
        return date.getLong(java.time.temporal.ChronoField.PROLEPTIC_MONTH);
    }
}
