import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Draws a year of GitHub contributions as a game of snake, except the snake is a cat that gets
 * longer with every day it eats. The result is one animated SVG, no JavaScript needed.
 *
 * GitHub Actions runs this once a day (.github/workflows/commit-cat.yml):
 *   java CommitCat.java [github username] [output folder]
 */
public class CommitCat {

    // ------------------------------------------------------------------ colours
    record Theme(String screen, String glow, String border, String empty, List<String> levels,
                 String text, String dim, String score, String fur, String outline, String eyes, String blush) {}

    static final Theme NIGHT = new Theme("#120f26", "#1b1738", "#3b3566", "#231e45",
            List.of("#5a4b9c", "#a29bfe", "#ff8fb1", "#f2c86e"),
            "#d8d2f5", "#7d74a8", "#f2c86e", "#0b0918", "#cfc6f4", "#f2c86e", "#ff8fb1");
    static final Theme AMBER = new Theme("#130c02", "#1f1404", "#5a3a0a", "#2a1b06",
            List.of("#6e460d", "#b5741a", "#ffa724", "#ffe0a0"),
            "#ffb545", "#8f5c14", "#ffe0a0", "#0d0801", "#ffb545", "#fff0cf", "#c47f1c");
    static final Theme GREEN = new Theme("#03130a", "#06200f", "#14532d", "#0a2a17",
            List.of("#17613a", "#25a35c", "#4dff91", "#d2ffe3"),
            "#4dff91", "#1f8a4c", "#d2ffe3", "#010a05", "#4dff91", "#e6fff0", "#25a35c");

    static final Theme THEME = NIGHT; // swap this for AMBER or GREEN to recolour the chart

    // ------------------------------------------------------------------ sizes and speed
    static final int CELL = 12, PITCH = 15;           // a day is 12px wide, 15px from the next one
    static final int LEFT = 50, TOP = 66;             // where the grid starts
    static final int START_LENGTH = 3, MAX_LENGTH = 30;
    static final double PAUSE = 1.2;                  // seconds to show the final score

    record Day(LocalDate date, int count, int level) {}
    record Cell(int col, int row) {
        int x() { return LEFT + col * PITCH + CELL / 2; }
        int y() { return TOP + row * PITCH + CELL / 2; }
    }

    public static void main(String[] args) throws Exception {
        List<Day> year = fetchYear(args[0]);
        Path out = Files.createDirectories(Path.of(args[1]));
        Files.writeString(out.resolve("commit-cat.svg"), draw(year));
        Files.writeString(out.resolve("commit-cat-phone.svg"), draw(lastWeeks(year, 24))); // easier to read on a phone
        System.out.printf("drew %d contributions%n", year.stream().mapToInt(Day::count).sum());
    }

    // ------------------------------------------------------------------ data
    /** Asks GitHub's GraphQL API for the same calendar that the profile page shows. */
    static List<Day> fetchYear(String login) throws IOException, InterruptedException {
        String query = "query($login:String!){user(login:$login){contributionsCollection{contributionCalendar{"
                + "weeks{contributionDays{date contributionCount contributionLevel}}}}}}";
        String body = "{\"query\":\"%s\",\"variables\":{\"login\":\"%s\"}}".formatted(query, login);
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(System.getenv().getOrDefault("GITHUB_GRAPHQL_URL", "https://api.github.com/graphql")))
                .header("Authorization", "Bearer " + System.getenv("GITHUB_TOKEN"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());

        List<String> levels = List.of("NONE", "FIRST_QUARTILE", "SECOND_QUARTILE", "THIRD_QUARTILE", "FOURTH_QUARTILE");
        List<Day> days = new ArrayList<>();
        Matcher day = Pattern.compile("\\{[^{}]*\"date\"[^{}]*}").matcher(response.body());
        while (day.find()) {
            days.add(new Day(LocalDate.parse(field(day.group(), "date")),
                    Integer.parseInt(field(day.group(), "contributionCount")),
                    levels.indexOf(field(day.group(), "contributionLevel"))));
        }
        if (days.isEmpty()) {
            throw new IOException("No calendar in the reply (HTTP " + response.statusCode() + "): " + response.body());
        }
        return days;
    }

    static String field(String json, String name) {
        Matcher m = Pattern.compile("\"" + name + "\"\\s*:\\s*\"?([\\w-]+)").matcher(json);
        if (!m.find()) throw new IllegalArgumentException(name + " is missing in " + json);
        return m.group(1);
    }

    static List<Day> lastWeeks(List<Day> days, int weeks) {
        LocalDate from = sunday(days.getLast().date()).minusWeeks(weeks - 1);
        return days.stream().filter(d -> !d.date().isBefore(from)).toList();
    }

    static LocalDate sunday(LocalDate d) {
        return d.minusDays(d.getDayOfWeek() == DayOfWeek.SUNDAY ? 0 : d.getDayOfWeek().getValue());
    }

    // ------------------------------------------------------------------ the route
    /**
     * One cell per step. The cat goes through the year week by week and never turns back left, and inside
     * a week it only moves up or only moves down, so it can't run into itself however long it gets.
     */
    static List<Cell> route(TreeMap<Integer, TreeSet<Integer>> food, int weeks) {
        List<Cell> path = new ArrayList<>();
        int col = -START_LENGTH - 1, row = food.isEmpty() ? 3 : food.firstEntry().getValue().first(), heading = 0;
        path.add(new Cell(col, row));
        for (var week : food.entrySet()) {
            int top = week.getValue().first(), bottom = week.getValue().last();
            while (col < week.getKey() - 1) { path.add(new Cell(++col, row)); heading = 0; }

            boolean inBetween = row > top && row < bottom;
            boolean endAtTop = inBetween ? heading > 0 || (heading == 0 && bottom - row <= row - top) : row >= bottom;
            int enter = inBetween ? (endAtTop ? bottom : top) : row;
            while (row != enter) path.add(new Cell(col, row += Integer.signum(enter - row)));

            path.add(new Cell(++col, row));
            int leave = endAtTop ? top : bottom;
            heading = Integer.signum(leave - row);
            while (row != leave) path.add(new Cell(col, row += Integer.signum(leave - row)));
        }
        int meals = food.values().stream().mapToInt(TreeSet::size).sum();
        int exit = weeks + Math.min(START_LENGTH + meals, MAX_LENGTH) + 2;   // walk off the screen, tail and all
        while (col < exit) path.add(new Cell(++col, row));
        return path;
    }

    // ------------------------------------------------------------------ the drawing
    static String draw(List<Day> days) {
        LocalDate start = sunday(days.getFirst().date());
        int weeks = (int) ChronoUnit.WEEKS.between(start, days.getLast().date()) + 1;
        int width = weeks * PITCH + 85, height = TOP + 7 * PITCH + 38;

        Map<Cell, Day> board = new java.util.HashMap<>();
        TreeMap<Integer, TreeSet<Integer>> food = new TreeMap<>();
        for (Day d : days) {
            Cell c = new Cell((int) ChronoUnit.DAYS.between(start, d.date()) / 7, d.date().getDayOfWeek().getValue() % 7);
            board.put(c, d);
            if (d.count() > 0) food.computeIfAbsent(c.col(), k -> new TreeSet<>()).add(c.row());
        }
        List<Cell> path = route(food, weeks);
        double step = Math.min(0.1, 26.0 / path.size());                    // busy years play faster
        Clock clock = new Clock(step, path.size() * step + PAUSE);

        StringBuilder css = new StringBuilder(), cells = new StringBuilder(), points = new StringBuilder();

        // the grid: every day is a square, and the ones with commits disappear when the cat gets there
        List<Integer> mealSteps = new ArrayList<>(), scores = new ArrayList<>();
        int score = 0;
        for (var e : board.entrySet().stream().sorted(Map.Entry.comparingByValue(java.util.Comparator.comparing(Day::date))).toList()) {
            cells.append(square(e.getKey(), THEME.empty(), ""));
        }
        for (int s = 0; s < path.size(); s++) {
            Day d = board.get(path.get(s));
            if (d == null || d.count() == 0) continue;
            String id = "d" + s;
            css.append("@keyframes %s{0%%{opacity:1}%s,100%%{opacity:0}}.%s{animation-name:%s}".formatted(id, clock.at(s), id, id));
            cells.append(square(path.get(s), THEME.levels().get(d.level() - 1), "class=\"eat " + id + "\""));

            String gain = "+" + d.count() * 10;                              // ten points per contribution
            css.append("@keyframes p%d{0%%,%s{opacity:0;transform:none}%s{opacity:1;transform:none}%s{opacity:1;transform:translateY(-9px)}%s,100%%{opacity:0;transform:translateY(-9px)}}.p%d{animation-name:p%d}"
                    .formatted(s, clock.at(s - 0.01), clock.at(s), clock.at(s + 5), clock.at(s + 5.01), s, s));
            points.append("<g class=\"pt p%d\">%s</g>".formatted(s,
                    text(gain, path.get(s).x() - gain.length() * 4.5, path.get(s).y() - 24, 1.5, THEME.score())));
            mealSteps.add(s);
            scores.add(score += d.count() * 10);
        }

        // the cat: its body is the route itself, drawn with a dash that slides along behind the head
        StringBuilder line = new StringBuilder("M" + path.getFirst().x() + " " + path.getFirst().y());
        StringBuilder head = new StringBuilder("@keyframes head{");
        int last = path.size() - 1;
        for (int from = 0; from < last; ) {
            int to = from + 1;
            while (to < last && sameWay(path.get(from), path.get(from + 1), path.get(to), path.get(to + 1))) to++;
            head.append(clock.at(from)).append(move(path.get(from), to - from));
            line.append("L").append(path.get(to).x()).append(" ").append(path.get(to).y());
            from = to;
        }
        head.append(clock.at(last)).append(",100%").append(move(path.get(last), 1)).append("}");
        css.append(head);
        css.append(body("rim", clock, mealSteps, last, 0)).append(body("fur", clock, mealSteps, last, 2)).append(body("tail", clock, mealSteps, last, -1));

        String cat = "<g fill=\"none\"><path class=\"tail\" d=\"%1$s\" stroke=\"%2$s\" stroke-width=\"3\"/><path class=\"rim\" d=\"%1$s\" stroke=\"%2$s\" stroke-width=\"14\"/><path class=\"fur\" d=\"%1$s\" stroke=\"%3$s\" stroke-width=\"10\"/></g><g class=\"head\">%4$s</g>"
                .formatted(line, THEME.outline(), THEME.fur(), face());

        // labels and score
        StringBuilder hud = new StringBuilder();
        hud.append(text("SCORE", 24, 20, 2, THEME.dim()));
        hud.append(counter(css, clock, mealSteps, scores, 24 + 6 * 12, 20));
        String best = "HI " + "%06d".formatted(score);
        hud.append(text(best, width - 24 - best.length() * 12 + 2, 20, 2, THEME.dim()));
        int previous = -9;
        for (int w = 0; w < weeks; w++) {
            LocalDate firstOfWeek = start.plusWeeks(w);
            boolean newMonth = w == 0 || firstOfWeek.getMonth() != start.plusWeeks(w - 1).getMonth();
            if (newMonth && w - previous >= 2 && w < weeks - 1) {
                hud.append(text(firstOfWeek.getMonth().name().substring(0, 3), LEFT + w * PITCH, TOP - 16, 1.25, THEME.dim()));
                previous = w;
            }
        }
        for (int r = 1; r < 7; r += 2) hud.append(text(".MTWTFS".substring(r, r + 1), LEFT - 17, TOP + r * PITCH + 2, 1.25, THEME.dim()));
        double legend = width - 24 - 5 * 13 - 34, bottom = TOP + 7 * PITCH + 12;
        hud.append(text("LESS", legend - 36, bottom + 1, 1.25, THEME.dim())).append(text("MORE", width - 24 - 29, bottom + 1, 1.25, THEME.dim()));
        for (int l = 0; l < 5; l++) {
            hud.append("<rect x=\"%s\" y=\"%s\" width=\"10\" height=\"10\" fill=\"%s\"/>".formatted(num(legend + l * 13 - 4), num(bottom), l == 0 ? THEME.empty() : THEME.levels().get(l - 1)));
        }

        String shared = ".eat,.pt,.head,.rim,.fur,.tail,.reel{animation-duration:%ss;animation-iteration-count:infinite;animation-timing-function:step-end}.pt{opacity:0;animation-timing-function:steps(5)}.head{animation-name:head;transform:translate(%dpx,%dpx)}.blink{animation:blink 3.2s step-end infinite;opacity:0}@keyframes blink{0%%{opacity:0}94%%{opacity:1}}@media (prefers-reduced-motion:reduce){*{animation:none!important}}"
                .formatted(num(clock.total()), path.get(START_LENGTH).x(), path.get(START_LENGTH).y());
        String title = "A year of contributions as a game of snake, played by a very long cat";
        return """
                <svg xmlns="http://www.w3.org/2000/svg" width="%1$d" height="%2$d" viewBox="0 0 %1$d %2$d" role="img" aria-label="%3$s"><title>%3$s</title>
                <defs><radialGradient id="tube" cx=".5" cy=".42" r=".75"><stop offset="0" stop-color="%4$s"/><stop offset="1" stop-color="%5$s"/></radialGradient>
                <pattern id="scan" width="4" height="4" patternUnits="userSpaceOnUse"><rect width="4" height="1.6" fill="#000" opacity=".18"/></pattern>
                <clipPath id="screen"><rect x="2" y="2" width="%6$d" height="%7$d" rx="9"/></clipPath>%8$s</defs>
                <style>%9$s%10$s</style>
                <rect x=".75" y=".75" width="%11$s" height="%12$s" rx="10" fill="url(#tube)" stroke="%13$s" stroke-width="1.5"/>
                <g clip-path="url(#screen)">%14$s
                %15$s
                %16$s%17$s<rect width="%1$d" height="%2$d" fill="url(#scan)"/></g></svg>
                """.formatted(width, height, title, THEME.glow(), THEME.screen(), width - 4, height - 4, glyphs(), shared, css,
                num(width - 1.5), num(height - 1.5), THEME.border(), cells, hud, cat, points);
    }

    /** Turns a step number into a percentage of the whole animation. */
    record Clock(double step, double total) {
        String at(double steps) { return num(Math.max(0, 100 * steps * step / total)) + "%"; }
    }

    static boolean sameWay(Cell a, Cell b, Cell c, Cell d) {
        return b.col() - a.col() == d.col() - c.col() && b.row() - a.row() == d.row() - c.row();
    }

    /** steps(n) makes the head jump from cell to cell instead of gliding, like the old phones did. */
    static String move(Cell c, int steps) {
        return "{transform:translate(%dpx,%dpx);animation-timing-function:steps(%d)}".formatted(c.x(), c.y(), steps);
    }

    /**
     * stroke-dasharray "0 gap length rest" shows one piece of the route. While the cat walks, the gap grows
     * and the piece moves along. For one step after a meal the gap stays put, so the piece gets longer.
     * trim shortens the dark inside so the rim closes around it, and -1 draws the thin tail behind the body.
     */
    static String body(String name, Clock clock, List<Integer> meals, int last, int trim) {
        StringBuilder css = new StringBuilder("@keyframes " + name + "{");
        css.append(clock.at(0)).append(dash(0, 0, trim, START_LENGTH));                    // walking in from the left
        int end = 0, from = START_LENGTH, length = START_LENGTH;                           // end = the cell the body ends in
        List<Integer> stops = new ArrayList<>();
        for (int m : meals) if (length++ < MAX_LENGTH) stops.add(m);
        stops.add(last);
        for (int stop : stops) {
            if (stop > from) css.append(clock.at(from)).append(dash(end, from, trim, stop - from));
            end += stop - from;
            if (stop < last) css.append(clock.at(stop)).append(dash(end, stop, trim, 1));   // growing: only the head moves
            from = stop < last ? stop + 1 : stop;
        }
        css.append(clock.at(last)).append(",100%").append(dash(end, last, trim, 1)).append("}");
        String still = dash(0, START_LENGTH, trim, 1);                                     // for viewers who turn animation off
        return css + ".%s{animation-name:%s;%s}".formatted(name, name, still.substring(1, still.indexOf(";")));
    }

    static String dash(int end, int head, int trim, int steps) {
        double gap = Math.max(0, end * PITCH), length = head * PITCH - gap;
        if (trim > 0) { gap += trim; length -= trim; }
        if (trim < 0) { double tip = Math.max(0, gap - 11); length = gap - tip; gap = tip; }
        return "{stroke-dasharray:0 %s %s 99999;animation-timing-function:steps(%d)}".formatted(num(gap), num(Math.max(0, length)), steps);
    }

    static String square(Cell c, String colour, String extra) {
        return "<rect %s x=\"%d\" y=\"%d\" width=\"%d\" height=\"%d\" fill=\"%s\"/>"
                .formatted(extra, c.x() - CELL / 2, c.y() - CELL / 2, CELL, CELL, colour).replace("<rect  ", "<rect ");
    }

    // ------------------------------------------------------------------ pixel art
    static final String[] FACE = {
            ".oo.......oo.",
            "okko.....okko",
            "okkkoooookkko",
            "okkkkkkkkkkko",
            "okeeekkkeeeko",
            "okeewkkkeewko",
            "okeeekkkeeeko",
            "okkkkkkkkkkko",
            "opppkkkkkpppo",
            "okkkkkkkkkkko",
            ".ooooooooooo.",
    };

    static String face() {
        Map<Character, String> paint = Map.of('o', THEME.outline(), 'k', THEME.fur(), 'e', THEME.eyes(), 'w', "#ffffff", 'p', THEME.blush());
        StringBuilder out = new StringBuilder("<g transform=\"scale(2) translate(-6.5 -6)\" shape-rendering=\"crispEdges\">");
        for (int y = 0; y < FACE.length; y++) {
            for (int x = 0; x < FACE[y].length(); ) {
                char c = FACE[y].charAt(x);
                int run = 1;
                while (x + run < FACE[y].length() && FACE[y].charAt(x + run) == c) run++;
                if (c != '.') out.append("<rect x=\"%d\" y=\"%d\" width=\"%d\" height=\"1\" fill=\"%s\"/>".formatted(x, y, run, paint.get(c)));
                x += run;
            }
        }
        String shut = "<rect x=\"%d\" y=\"4\" width=\"3\" height=\"3\" fill=\"" + THEME.fur() + "\"/><rect x=\"%d\" y=\"5\" width=\"3\" height=\"1\" fill=\"" + THEME.eyes() + "\"/>";
        return out + "<g class=\"blink\">" + shut.formatted(2, 2) + shut.formatted(8, 8) + "</g></g>";
    }

    /** A 5x7 pixel font. Each letter is seven rows, one hex byte per row. */
    static final Map<Character, String> FONT = new TreeMap<>();
    static {
        String letters = """
                A0E11111F111111 B1E11111E11111E C0E11101010110E D1E11111111111E E1F10101E10101F F1F10101E101010 G0E11101711110F
                H1111111F111111 I0E04040404040E J0702020202120C K11121418141211 L1010101010101F M111B1515111111 N11191915131311
                O0E11111111110E P1E11111E101010 R1E11111E141211 S0F10100E01011E T1F040404040404 U1111111111110E V11111111110A04
                W111111151 51B11 X11110A040A1111 Y11110A04040404 Z1F01020408101F
                00E11131519110E 1040C040404040E 20E11010204081F 31F02040201110E 402060A121F0202 51F101E0101110E 60608101E11110E
                71F010204080808 80E11110E11110E 90E11110F01020C +0004041F040400 -0000001F000000""";
        Matcher m = Pattern.compile("(\\S)([0-9A-F]{14})").matcher(letters.replace("1 51B11", "151B11"));
        while (m.find()) FONT.put(m.group(1).charAt(0), m.group(2));
    }

    static String glyphs() {
        StringBuilder out = new StringBuilder();
        FONT.forEach((c, rows) -> {
            StringBuilder d = new StringBuilder();
            for (int y = 0; y < 7; y++) {
                int bits = Integer.parseInt(rows.substring(y * 2, y * 2 + 2), 16);
                for (int x = 0; x < 5; x++) if ((bits >> (4 - x) & 1) == 1) d.append("M%d %dh1v1h-1z".formatted(x, y));
            }
            out.append("<path id=\"c%d\" d=\"%s\"/>".formatted((int) c, d));
        });
        return out.toString();
    }

    static String text(String s, double x, double y, double size, String colour) {
        StringBuilder out = new StringBuilder("<g fill=\"%s\" transform=\"translate(%s %s) scale(%s)\">".formatted(colour, num(x), num(y), num(size)));
        for (int i = 0; i < s.length(); i++) if (FONT.containsKey(s.charAt(i))) out.append("<use href=\"#c%d\" x=\"%d\"/>".formatted((int) s.charAt(i), i * 6));
        return out.append("</g>").toString();
    }

    /** Six number reels, like the ones on a pinball machine. Each one jumps to its next digit after a meal. */
    static String counter(StringBuilder css, Clock clock, List<Integer> meals, List<Integer> scores, int x, int y) {
        StringBuilder out = new StringBuilder("<clipPath id=\"reels\"><rect x=\"%d\" y=\"%d\" width=\"72\" height=\"14\"/></clipPath><g clip-path=\"url(#reels)\">".formatted(x, y));
        for (int place = 0; place < 6; place++) {
            int unit = (int) Math.pow(10, 5 - place), shown = 0;
            StringBuilder frames = new StringBuilder("0%{transform:none}");
            for (int i = 0; i < meals.size(); i++) {
                int digit = scores.get(i) / unit % 10;
                if (digit != shown) frames.append(clock.at(meals.get(i))).append("{transform:translateY(%dpx)}".formatted(-20 * digit));
                shown = digit;
            }
            css.append("@keyframes r%d{%s100%%{transform:translateY(%dpx)}}.r%d{animation-name:r%d}".formatted(place, frames, -20 * shown, place, place));
            StringBuilder reel = new StringBuilder();
            for (int n = 0; n < 10; n++) reel.append(text(String.valueOf(n), x + place * 12, y + n * 20, 2, THEME.score()));
            out.append("<g class=\"reel r%d\">%s</g>".formatted(place, reel));
        }
        return out.append("</g>").toString();
    }

    static String num(double v) {
        String s = String.format(Locale.ROOT, "%.3f", v);
        return s.replaceAll("\\.?0+$", "");
    }
}
