package com.lankaautocare.api.service.insight;

import com.lankaautocare.api.entity.Complaint;
import com.lankaautocare.api.entity.CustomerInvoice;
import com.lankaautocare.api.entity.DayClose;
import com.lankaautocare.api.entity.FuelSale;
import com.lankaautocare.api.entity.ShiftHandover;
import com.lankaautocare.api.repository.ComplaintRepository;
import com.lankaautocare.api.repository.CustomerInvoiceRepository;
import com.lankaautocare.api.repository.DayCloseRepository;
import com.lankaautocare.api.repository.FuelSaleRepository;
import com.lankaautocare.api.repository.ShiftHandoverRepository;
import com.lankaautocare.api.service.AnalyticsService;
import com.lankaautocare.api.service.AnalyticsService.DayTakings;
import com.lankaautocare.api.service.ai.AiProvider.AiReply;
import com.lankaautocare.api.service.ai.AiProvider.AiRequest;
import com.lankaautocare.api.service.ai.AiService;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.TextStyle;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// The owner's note for one day, in plain words. Java works out every fact and
// figure from the books; the AI model only turns the most important facts into a
// short paragraph. Before that paragraph is shown, Java checks that every figure
// came through unchanged and that no number was added. If the check fails (small
// models do get numbers wrong) the plain Java version is shown instead, so the
// owner is never told a wrong number.
@Service
public class DailyBriefService {

    public static final String PENDING = "PENDING";   // the AI is writing; the plain version is shown meanwhile
    public static final String AI = "AI";             // AI paragraph, figures checked
    public static final String PLAIN = "PLAIN";       // the plain Java version

    // severity:    HIGH (act today), MEDIUM (look at it), INFO (for the record)
    // figures:     what must appear unchanged in the AI's paragraph
    // aboutPerson: names a member of staff. Such a fact is never reworded by the AI;
    //              it is shown exactly as Java wrote it, so the tone about people stays neutral.
    public record Fact(String severity, String sentence, List<String> figures, boolean aboutPerson) {
        public Fact(String severity, String sentence, List<String> figures) {
            this(severity, sentence, figures, false);
        }
    }

    public record Brief(LocalDate date, String text, String source, String note, List<Fact> facts, LocalDateTime generatedAt) {}

    // Only the most important facts go to the model: a 3-4 sentence paragraph can't carry more.
    static final int FACTS_FOR_AI = 5;
    private static final int MAX_TOKENS = 260;
    static final double RETRY_TEMPERATURE = 0.6;

    static final String SYSTEM_PROMPT = """
            You write the daily note for the owner of Lanka Auto Care, a vehicle service centre and fuel station.
            Rewrite the numbered facts as one short paragraph in plain, friendly English.
            Write exactly one sentence for each fact, in the same order. Never combine two facts in one sentence
            and never link one fact to another (do not suggest one caused another).
            Copy every number, amount, percentage and name exactly as written, including "Rs.", commas and "%".
            Do not add any number, date, time period, cause, blame or advice that is not in the fact.
            No greeting, no sign-off, no numbering, no list.""";

    private static final Pattern NUMBER = Pattern.compile("\\d[\\d,]*(?:\\.\\d+)?");
    // phi3 sometimes breaks a word at an apostrophe ("shop'thetaken", "Tuesday'de"). Only
    // the usual English endings are allowed after one: 's 't 're 'll 've 'd 'm, or none.
    private static final Pattern GARBLED = Pattern.compile("\\w+'(?!(?:s|t|re|ll|ve|d|m)\\b)\\w+", Pattern.CASE_INSENSITIVE);
    // A sentence ends at . ! or ? followed by a space and a capital or digit, but not after "Rs.".
    private static final Pattern SENTENCE_END = Pattern.compile("(?<!\\bRs\\.)(?<=[.!?])\\s+(?=[A-Z0-9\"])");
    private static final List<String> SEVERITY_ORDER = List.of("HIGH", "MEDIUM", "INFO");

    @Autowired private AnalyticsService analyticsService;
    @Autowired private FuelSaleRepository fuelSaleRepository;
    @Autowired private ShiftHandoverRepository shiftHandoverRepository;
    @Autowired private DayCloseRepository dayCloseRepository;
    @Autowired private CustomerInvoiceRepository invoiceRepository;
    @Autowired private ComplaintRepository complaintRepository;
    @Autowired private AttendantAnomalyService attendantAnomalyService;
    @Autowired private StockForecastService stockForecastService;
    @Autowired private AiService aiService;

    // The brief can use a different local model from the main one (see application.properties).
    @Value("${autocare.ai.model.brief:}")
    private String briefModel;

    @Value("${autocare.fuel.cash-variance-tolerance:100}")
    private double shiftTolerance;

    // AI paragraphs already written, per day. Reused while that day's facts stay the same.
    private final Map<LocalDate, Brief> written = new ConcurrentHashMap<>();
    private final Set<LocalDate> inProgress = ConcurrentHashMap.newKeySet();

    private final ExecutorService worker = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(10), r -> {
                Thread t = new Thread(r, "daily-brief");
                t.setDaemon(true);
                return t;
            });

    // Returns at once: the AI paragraph if it's ready for today's facts, otherwise
    // the plain version (marked PENDING while the AI writes in the background).
    public Brief brief(LocalDate day) {
        List<Fact> facts = facts(day);
        Brief cached = written.get(day);
        if (cached != null && cached.facts().equals(facts)) return cached;

        String plain = plainText(facts);
        if (!aiService.isAvailable()) {
            return new Brief(day, plain, PLAIN, "AI is switched off or not running.", facts, LocalDateTime.now());
        }
        if (inProgress.add(day)) {
            try {
                worker.execute(() -> {
                    try {
                        written.put(day, write(day, facts));
                    } finally {
                        inProgress.remove(day);
                    }
                });
            } catch (RejectedExecutionException e) {
                inProgress.remove(day);
            }
        }
        return new Brief(day, plain, PENDING, null, facts, LocalDateTime.now());
    }

    // The facts the AI may reword: none about people, and only the most important few.
    static List<Fact> forAi(List<Fact> facts) {
        List<Fact> out = facts.stream().filter(f -> !f.aboutPerson()).toList();
        return out.subList(0, Math.min(FACTS_FOR_AI, out.size()));
    }

    // Asks the model (twice at most) and keeps its paragraph only if it passes the figure check.
    // Facts about staff go in front of it word for word.
    Brief write(LocalDate day, List<Fact> facts) {
        List<Fact> people = facts.stream().filter(Fact::aboutPerson).toList();
        List<Fact> top = forAi(facts);
        if (top.isEmpty()) return new Brief(day, plainText(facts), PLAIN, null, facts, LocalDateTime.now());
        String verbatim = plainText(people);
        StringBuilder prompt = new StringBuilder();
        for (int i = 0; i < top.size(); i++) prompt.append(i + 1).append(". ").append(top.get(i).sentence()).append('\n');

        String problem = "AI is switched off or not running.";
        for (int attempt = 0; attempt < 2; attempt++) {
            // The first try is the model's most likely answer; asking again the same way would
            // repeat it word for word, so the retry allows a little variety.
            double temperature = attempt == 0 ? 0 : RETRY_TEMPERATURE;
            Optional<AiReply> reply = aiService.generate(new AiRequest(SYSTEM_PROMPT, prompt.toString(), null, MAX_TOKENS, temperature,
                    briefModel == null || briefModel.isBlank() ? null : briefModel.trim()));
            if (reply.isEmpty()) break;
            String text = tidy(reply.get().text());
            Optional<String> failed = check(text, top);
            if (failed.isEmpty()) failed = mentionsPeople(text, people);
            if (failed.isEmpty()) {
                return new Brief(day, (verbatim + " " + text).trim(), AI,
                        "Written by " + reply.get().model() + "; every figure checked against the books"
                                + (people.isEmpty() ? "." : ", and what it says about staff is shown exactly as recorded."),
                        facts, LocalDateTime.now());
            }
            problem = "The AI's version was not used: " + failed.get();
        }
        return new Brief(day, plainText(facts), PLAIN, problem, facts, LocalDateTime.now());
    }

    // Empty when the paragraph is safe to show; otherwise what was wrong with it.
    // Sentence i must carry fact i: all of its figures, no number that isn't in that
    // fact, and no name or figure that belongs only to another fact. So the model can
    // reword a fact but can't change a figure, invent one, or tie two facts together.
    static Optional<String> check(String text, List<Fact> facts) {
        if (text.isBlank()) return Optional.of("it was empty.");
        if (text.length() > 1200) return Optional.of("it was too long.");
        Matcher garbled = GARBLED.matcher(text);
        if (garbled.find()) return Optional.of("it contained a garbled word (\"" + garbled.group() + "\").");
        List<String> sentences = sentences(digitsForWords(text));
        if (sentences.size() != facts.size())
            return Optional.of("it had " + sentences.size() + " sentences for " + facts.size() + " facts.");

        for (int i = 0; i < facts.size(); i++) {
            String sentence = sentences.get(i).toLowerCase(Locale.ROOT);
            Fact fact = facts.get(i);
            for (String figure : fact.figures()) {
                String f = figure.toLowerCase(Locale.ROOT);
                boolean present = NUMBER.matcher(f).matches() ? containsWord(sentence, f) : sentence.contains(f);
                if (!present) return Optional.of("it left out or changed \"" + figure + "\".");
            }
            List<String> allowed = numbersIn(fact.sentence());
            for (String n : numbersIn(sentences.get(i))) {
                if (!allowed.contains(n)) return Optional.of("it put the number \"" + n + "\" where the books don't have it.");
            }
            String factLower = fact.sentence().toLowerCase(Locale.ROOT);
            for (int j = 0; j < facts.size(); j++) {
                if (j == i) continue;
                for (String figure : facts.get(j).figures()) {
                    String f = figure.toLowerCase(Locale.ROOT);
                    if (!factLower.contains(f) && containsWord(sentence, f))
                        return Optional.of("it mixed \"" + figure + "\" into another fact.");
                }
            }
        }
        return Optional.empty();
    }

    private static final List<String> NUMBER_WORDS = List.of("zero", "one", "two", "three", "four", "five", "six", "seven", "eight",
            "nine", "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen", "twenty");
    private static final Pattern NUMBER_WORD = Pattern.compile("\\b(" + String.join("|", NUMBER_WORDS) + ")\\b", Pattern.CASE_INSENSITIVE);

    // "three invoices" -> "3 invoices", so a number written as a word is checked like any other.
    static String digitsForWords(String text) {
        Matcher m = NUMBER_WORD.matcher(text);
        StringBuilder out = new StringBuilder();
        while (m.find()) m.appendReplacement(out, String.valueOf(NUMBER_WORDS.indexOf(m.group(1).toLowerCase(Locale.ROOT))));
        m.appendTail(out);
        return out.toString();
    }

    // The AI isn't given the facts about staff, so it has no business naming anyone.
    static Optional<String> mentionsPeople(String text, List<Fact> people) {
        String lower = text.toLowerCase(Locale.ROOT);
        for (Fact f : people)
            for (String figure : f.figures())
                if (!NUMBER.matcher(figure).find() && containsWord(lower, figure.toLowerCase(Locale.ROOT)))
                    return Optional.of("it mentioned \"" + figure + "\", a person it wasn't told about.");
        return Optional.empty();
    }

    static List<String> sentences(String text) {
        return List.of(SENTENCE_END.split(text.trim()));
    }

    // Whole-word match, so "3" isn't found inside "Rs. 4,300" or "30".
    private static boolean containsWord(String haystack, String word) {
        return Pattern.compile("(?<![\\w,.])" + Pattern.quote(word) + "(?![\\w,])").matcher(haystack).find();
    }

    static List<String> numbersIn(String s) {
        List<String> out = new ArrayList<>();
        Matcher m = NUMBER.matcher(s);
        while (m.find()) out.add(m.group().replaceAll("[,.]$", ""));
        return out;
    }

    // Small models like to wrap the paragraph in quotes or a heading; take that off.
    static String tidy(String text) {
        String t = text.trim();
        if (t.startsWith("\"") && t.endsWith("\"") && t.length() > 1) t = t.substring(1, t.length() - 1).trim();
        return t.replaceAll("\\s*\\n\\s*", " ");
    }

    static String plainText(List<Fact> facts) {
        return String.join(" ", facts.stream().map(Fact::sentence).toList());
    }

    // --- The facts -------------------------------------------------------------------

    List<Fact> facts(LocalDate day) {
        List<Fact> out = new ArrayList<>();
        LocalDateTime start = day.atStartOfDay(), end = day.plusDays(1).atStartOfDay();
        String dayName = day.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.ENGLISH);

        // Takings against the same weekday last week.
        DayTakings now = analyticsService.takingsOn(day);
        DayTakings before = analyticsService.takingsOn(day.minusWeeks(1));
        String total = rs(now.total());
        if (before.total().signum() > 0) {
            double change = now.total().subtract(before.total()).doubleValue() / before.total().doubleValue() * 100;
            String pct = String.format("%.1f%%", Math.abs(change));
            out.add(new Fact(change <= -10 ? "MEDIUM" : "INFO",
                    String.format("Takings were %s, %s %s on last %s (%s).", total, change < 0 ? "down" : "up", pct, dayName, rs(before.total())),
                    List.of(total, pct)));
        } else {
            out.add(new Fact("INFO", "Takings were " + total + ".", List.of(total)));
        }
        if (now.total().signum() > 0) {
            out.add(new Fact("INFO", String.format("Fuel brought in %s, the workshop %s and counter sales %s.", rs(now.fuel()), rs(now.workshop()), rs(now.pos())),
                    List.of(rs(now.fuel()), rs(now.workshop()), rs(now.pos()))));
        }

        // Fuel sold and voided.
        List<FuelSale> sales = fuelSaleRepository.findBySaleDateBetween(start, end);
        long voided = sales.stream().filter(FuelSale::isVoided).count();
        double litres = sales.stream().filter(s -> !s.isVoided() && s.getLitersPumped() != null).mapToDouble(FuelSale::getLitersPumped).sum();
        if (!sales.isEmpty()) {
            String l = String.format("%,.0f", litres);
            boolean manyVoids = voided > 0 && (double) voided / sales.size() > 0.03;
            out.add(new Fact(manyVoids ? "MEDIUM" : "INFO",
                    String.format("%s litres of fuel were sold and %d sale%s voided.", l, voided, voided == 1 ? " was" : "s were"),
                    List.of(l)));
        }

        // Shifts that ended short of cash.
        List<ShiftHandover> shifts = shiftHandoverRepository.findByShiftStartedAtBetween(start, end).stream()
                .filter(h -> h.getVariance() != null).toList();
        List<ShiftHandover> short_ = shifts.stream().filter(h -> h.getVariance().doubleValue() < -shiftTolerance)
                .sorted(Comparator.comparing(ShiftHandover::getVariance)).toList();
        if (!short_.isEmpty()) {
            ShiftHandover worst = short_.get(0);
            String amount = rs(worst.getVariance().abs());
            out.add(new Fact("HIGH", String.format("%d of %d shifts ended short of cash, the largest %s by %s on pump %d.",
                    short_.size(), shifts.size(), amount, worst.getAttendantUsername(), worst.getPumpNumber()),
                    List.of(amount, worst.getAttendantUsername()), true));
        }

        // Day close.
        Optional<DayClose> close = dayCloseRepository.findByBusinessDate(day);
        if (close.isPresent() && close.get().getCashVariance() != null && close.get().getCashVariance().abs().doubleValue() > shiftTolerance) {
            BigDecimal v = close.get().getCashVariance();
            String amount = rs(v.abs());
            out.add(new Fact(v.signum() < 0 ? "HIGH" : "MEDIUM", "The day close found cash " + amount + (v.signum() < 0 ? " short." : " over."), List.of(amount)));
        } else if (close.isEmpty() && day.isBefore(LocalDate.now())) {
            out.add(new Fact("MEDIUM", "The day has not been closed in the books yet.", List.of()));
        }

        // Attendants whose pattern stands out (one fact per person).
        Map<String, List<String>> byAttendant = new LinkedHashMap<>();
        for (AttendantAnomalyService.Finding f : attendantAnomalyService.findings()) {
            byAttendant.computeIfAbsent(f.attendant(), k -> new ArrayList<>()).add(switch (f.metric()) {
                case "VOID_RATE" -> "voided sales";
                case "CASH_SHORT" -> "cash shortages";
                default -> "unrecorded litres";
            });
        }
        byAttendant.forEach((who, what) -> out.add(new Fact("HIGH",
                String.format("%s stands out from the other attendants for %s over the last 30 days.", who, joinWords(what)), List.of(who), true)));

        // Stock that has to be ordered today.
        List<String> orderNow = new ArrayList<>();
        stockForecastService.fuel().stream().filter(f -> StockForecastService.ORDER_NOW.equals(f.status())).forEach(f -> orderNow.add(f.name()));
        stockForecastService.parts().stream().filter(f -> StockForecastService.ORDER_NOW.equals(f.status())).forEach(f -> orderNow.add(f.name()));
        if (!orderNow.isEmpty()) {
            String n = String.valueOf(orderNow.size());
            out.add(new Fact("HIGH", String.format("%s item%s will run out before a new delivery could arrive, so %s to be ordered now: %s.",
                    n, orderNow.size() == 1 ? "" : "s", orderNow.size() == 1 ? "it needs" : "they need", joinWords(orderNow)), List.copyOf(orderNow)));
        }

        // Customers' bills unpaid for more than 30 days.
        List<CustomerInvoice> old = invoiceRepository.findByStatusInOrderByIssuedAtAsc(List.of(CustomerInvoice.UNPAID, CustomerInvoice.PARTIALLY_PAID)).stream()
                .filter(i -> i.getIssuedAt() != null && ChronoUnit.DAYS.between(i.getIssuedAt().toLocalDate(), day) > 30).toList();
        if (!old.isEmpty()) {
            String n = String.valueOf(old.size());
            String owed = rs(old.stream().map(i -> i.getBalanceDue() == null ? BigDecimal.ZERO : i.getBalanceDue()).reduce(BigDecimal.ZERO, BigDecimal::add));
            out.add(new Fact("MEDIUM", String.format("%s customer invoice%s totalling %s %s unpaid for over 30 days.", n, old.size() == 1 ? "" : "s", owed, old.size() == 1 ? "is" : "are"),
                    List.of(n, owed)));
        }

        // Urgent complaints still open.
        long urgent = complaintRepository.findByStatusNot(Complaint.RESOLVED).stream().filter(c -> "URGENT".equals(c.getPriority())).count();
        if (urgent > 0) {
            String n = String.valueOf(urgent);
            out.add(new Fact("MEDIUM", String.format("%s urgent customer complaint%s still open.", n, urgent == 1 ? " is" : "s are"), List.of(n)));
        }

        // Most important first; the order within a level is kept.
        List<Fact> sorted = new ArrayList<>(out);
        sorted.sort(Comparator.comparingInt(f -> SEVERITY_ORDER.indexOf(f.severity())));
        return sorted;
    }

    private static String rs(BigDecimal amount) {
        return String.format("Rs. %,d", amount.setScale(0, RoundingMode.HALF_UP).longValue());
    }

    private static String joinWords(List<String> items) {
        if (items.size() <= 1) return String.join("", items);
        return String.join(", ", items.subList(0, items.size() - 1)) + " and " + items.get(items.size() - 1);
    }

    @PreDestroy
    void stop() {
        worker.shutdownNow();
    }
}
