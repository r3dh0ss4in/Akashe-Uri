import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.awt.geom.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Akashe Uri
public class Main extends JPanel implements ActionListener, KeyListener {

    // ---------- Settings ----------
    static final int WIDTH = 800;
    static final int HEIGHT = 600;
    static final double ROCKET_SPEED = 6;
    static final int OVER_DELAY = 55;               // frames of explosion before the game-over box appears
    static final int MAX_NAME = 12;
    static final Path SCORE_FILE = Paths.get("scores.json");

    // ---------- Screens ----------
    enum State { MENU, PLAYING, GAME_OVER, SCORES, HELP, CREDITS }

    // ---------- Small helper classes ----------
    static class Star {
        double x, y, speed, size, phase;
        Color tint;
    }

    static class Particle {
        double x, y, vx, vy, size;
        int life, maxLife;
        Color color;
    }

    static class MenuButton {
        String label;
        Rectangle2D.Double r;
        Runnable action;

        MenuButton(String label, double x, double y, double w, double h, Runnable action) {
            this.label = label;
            this.r = new Rectangle2D.Double(x, y, w, h);
            this.action = action;
        }
    }

    static class ScoreEntry {
        String name, date;
        int score;

        ScoreEntry(String name, int score, String date) {
            this.name = name;
            this.score = score;
            this.date = date;
        }
    }

    static class Asteroid {
        double x, y, vx, vy, rot, rotSpeed, r;
        Path2D.Double shape = new Path2D.Double();   // lumpy outline in local coordinates
        Color base;
        double[] cx = new double[3], cy = new double[3], cr = new double[3];  // craters

        Asteroid(Random rnd, double x, double r, double vy) {
            this.x = x;
            this.y = -r * 2;
            this.r = r;
            this.vx = (rnd.nextDouble() - 0.5) * 1.6;
            this.vy = vy;
            this.rot = rnd.nextDouble() * Math.PI * 2;
            this.rotSpeed = (rnd.nextDouble() - 0.5) * 0.06;

            int g = 95 + rnd.nextInt(45);
            base = new Color(g + 25, g + 5, g - 15);

            int n = 11;
            for (int i = 0; i < n; i++) {
                double ang = i * 2 * Math.PI / n;
                double rr = r * (0.75 + rnd.nextDouble() * 0.35);
                double px = Math.cos(ang) * rr;
                double py = Math.sin(ang) * rr;
                if (i == 0) shape.moveTo(px, py); else shape.lineTo(px, py);
            }
            shape.closePath();

            for (int i = 0; i < 3; i++) {
                cr[i] = r * (0.10 + rnd.nextDouble() * 0.12);
                double ang = rnd.nextDouble() * Math.PI * 2;
                double dist = rnd.nextDouble() * r * 0.45;
                cx[i] = Math.cos(ang) * dist;
                cy[i] = Math.sin(ang) * dist;
            }
        }
    }

    // ---------- Game state ----------
    Timer timer;
    Random rnd = new Random();
    ArrayList<Star> stars = new ArrayList<>();
    ArrayList<Asteroid> asteroids = new ArrayList<>();
    ArrayList<Particle> particles = new ArrayList<>();
    ArrayList<ScoreEntry> scores = new ArrayList<>();
    ArrayList<MenuButton> buttons = new ArrayList<>();
    Asteroid menuRock = new Asteroid(rnd, 650, 48, 0);   // decoration for the main menu

    State state = State.MENU;
    boolean paused;
    int hover = -1;                  // which button the mouse / keyboard is on

    double px, py;                   // rocket position (center)
    double tilt;                     // rocket lean when moving sideways
    boolean up, down, left, right;

    int frames, tick;                // frames = time alive, tick = always counts (animations)
    int score;
    int spawnTimer, spawnInterval;
    double shake;                    // screen shake strength
    int flash;                       // white flash when we explode
    double planetX = 150, planetY = 380;

    // Game-over screen
    int overTimer;
    String nameInput = "";
    String lastName = "";
    boolean saved;
    String saveMessage = "";
    boolean newRecord;

    public Main() {
        setPreferredSize(new Dimension(WIDTH, HEIGHT));
        setFocusable(true);
        addKeyListener(this);

        MouseAdapter mouse = new MouseAdapter() {
            @Override
            public void mouseMoved(MouseEvent e) {
                updateHover(e.getPoint());
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                updateHover(e.getPoint());
            }

            @Override
            public void mousePressed(MouseEvent e) {
                requestFocusInWindow();
                int i = buttonAt(e.getPoint());
                if (i >= 0) buttons.get(i).action.run();
            }
        };
        addMouseListener(mouse);
        addMouseMotionListener(mouse);

        initStars();
        loadScores();
        resetGame();
        menuRock.y = 340;
        setState(State.MENU);

        timer = new Timer(16, this);   // about 60 FPS
        timer.start();
    }

    // =====================================================================
    //  Screens and buttons
    // =====================================================================
    void setState(State s) {
        state = s;
        paused = false;
        if (s == State.MENU || s == State.SCORES || s == State.HELP || s == State.CREDITS) {
            asteroids.clear();
            particles.clear();
            frames = 0;
            shake = 0;
            flash = 0;
        }
        refreshButtons();
    }

    void addButton(String label, double x, double y, double w, double h, Runnable action) {
        buttons.add(new MenuButton(label, x, y, w, h, action));
    }

    // Builds the clickable buttons for whatever screen is showing
    void refreshButtons() {
        buttons.clear();
        hover = -1;
        int cx = WIDTH / 2;

        switch (state) {
            case MENU: {
                String[] labels = {"START", "SCORES", "HELP", "CREDITS", "QUIT"};
                Runnable[] actions = {
                        this::startGame,
                        () -> { loadScores(); setState(State.SCORES); },
                        () -> setState(State.HELP),
                        () -> setState(State.CREDITS),
                        () -> System.exit(0)
                };
                for (int i = 0; i < labels.length; i++) {
                    addButton(labels[i], cx - 130, 245 + i * 60, 260, 46, actions[i]);
                }
                break;
            }
            case SCORES:
            case HELP:
            case CREDITS:
                addButton("BACK", cx - 110, 525, 220, 44, () -> setState(State.MENU));
                break;
            case PLAYING:
                if (paused) {
                    addButton("RESUME", cx - 130, 255, 260, 46, () -> setPaused(false));
                    addButton("MAIN MENU", cx - 130, 320, 260, 46, this::goHome);
                }
                break;
            case GAME_OVER:
                if (overTimer >= OVER_DELAY) {
                    addButton("RESTART", cx - 215, 410, 200, 46, this::startGame);
                    addButton("HOME", cx + 15, 410, 200, 46, this::goHome);
                }
                break;
        }
    }

    int buttonAt(Point p) {
        for (int i = 0; i < buttons.size(); i++) {
            if (buttons.get(i).r.contains(p)) return i;
        }
        return -1;
    }

    void updateHover(Point p) {
        hover = buttonAt(p);
        setCursor(Cursor.getPredefinedCursor(hover >= 0 ? Cursor.HAND_CURSOR : Cursor.DEFAULT_CURSOR));
    }

    void startGame() {
        saveIfPending();                 // restarting from game over also saves the score
        resetGame();
        setState(State.PLAYING);
        setCursor(Cursor.getDefaultCursor());
    }

    void goHome() {
        saveIfPending();
        setState(State.MENU);
        setCursor(Cursor.getDefaultCursor());
    }

    void setPaused(boolean p) {
        paused = p;
        up = down = left = right = false;
        refreshButtons();
    }

    void initStars() {
        int[] counts = {70, 45, 25};              // far, middle, near layers
        double[] speeds = {0.5, 1.2, 2.4};
        double[] sizes = {1.2, 1.8, 2.6};
        Color[] tints = {Color.WHITE, new Color(190, 210, 255), new Color(255, 240, 200)};
        for (int layer = 0; layer < 3; layer++) {
            for (int i = 0; i < counts[layer]; i++) {
                Star s = new Star();
                s.x = rnd.nextInt(WIDTH);
                s.y = rnd.nextInt(HEIGHT);
                s.speed = speeds[layer];
                s.size = sizes[layer];
                s.phase = rnd.nextDouble() * 10;
                s.tint = tints[rnd.nextInt(tints.length)];
                stars.add(s);
            }
        }
    }

    void resetGame() {
        asteroids.clear();
        particles.clear();
        px = WIDTH / 2.0;
        py = HEIGHT - 110;
        tilt = 0;
        up = down = left = right = false;
        frames = 0;
        score = 0;
        spawnTimer = 0;
        spawnInterval = 50;
        shake = 0;
        flash = 0;
        paused = false;
    }

    // =====================================================================
    //  Scores (saved as JSON)
    // =====================================================================
    int bestScore() {
        return scores.isEmpty() ? 0 : scores.get(0).score;   // list is kept sorted, best first
    }

    void sortScores() {
        scores.sort((a, b) -> Integer.compare(b.score, a.score));
    }

    void saveIfPending() {
        if (state == State.GAME_OVER && !saved) saveScoreOnce();
    }

    // Called when the window is closed too, so a score is never lost
    void autoSave() {
        saveIfPending();
    }

    void saveScoreOnce() {
        if (saved) return;
        saved = true;
        String name = nameInput.trim();
        lastName = name;                       // pre-fills the box next game (empty stays empty)
        if (name.isEmpty()) name = "Player";
        nameInput = name;

        scores.add(new ScoreEntry(name, score, LocalDate.now().toString()));
        sortScores();
        try {
            writeScores();
            saveMessage = "Score saved as " + name + "!";
        } catch (IOException ex) {
            saveMessage = "Could not save score: " + ex.getMessage();
        }
    }

    // Writes e.g.  [ {"name": "Avijit", "score": 12, "date": "2026-12-12"}, ... ]
    void writeScores() throws IOException {
        StringBuilder sb = new StringBuilder("[\n");
        for (int i = 0; i < scores.size(); i++) {
            ScoreEntry e = scores.get(i);
            sb.append("  {\"name\": \"").append(jsonEscape(e.name))
                    .append("\", \"score\": ").append(e.score)
                    .append(", \"date\": \"").append(jsonEscape(e.date)).append("\"}");
            if (i < scores.size() - 1) sb.append(",");
            sb.append("\n");
        }
        sb.append("]\n");
        Files.write(SCORE_FILE, sb.toString().getBytes(StandardCharsets.UTF_8));
    }

    static final Pattern OBJECT_P = Pattern.compile("\\{(?:[^{}\"]|\"(?:[^\"\\\\]|\\\\.)*\")*\\}");
    static final Pattern NAME_P = Pattern.compile("\"name\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");
    static final Pattern SCORE_P = Pattern.compile("\"score\"\\s*:\\s*(\\d+)");
    static final Pattern DATE_P = Pattern.compile("\"date\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");

    void loadScores() {
        scores.clear();
        try {
            if (Files.exists(SCORE_FILE)) {
                String text = new String(Files.readAllBytes(SCORE_FILE), StandardCharsets.UTF_8);
                Matcher obj = OBJECT_P.matcher(text);
                while (obj.find()) {
                    String o = obj.group();
                    Matcher n = NAME_P.matcher(o);
                    Matcher s = SCORE_P.matcher(o);
                    Matcher d = DATE_P.matcher(o);
                    if (n.find() && s.find()) {
                        String date = d.find() ? jsonUnescape(d.group(1)) : "";
                        scores.add(new ScoreEntry(jsonUnescape(n.group(1)), Integer.parseInt(s.group(1)), date));
                    }
                }
            }
        } catch (IOException | NumberFormatException ex) {
            // a missing or damaged file just means "no scores yet"
        }
        sortScores();
    }

    static String jsonEscape(String s) {
        StringBuilder sb = new StringBuilder();
        for (char c : s.toCharArray()) {
            if (c == '"') sb.append("\\\"");
            else if (c == '\\') sb.append("\\\\");
            else sb.append(c);
        }
        return sb.toString();
    }

    static String jsonUnescape(String s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                sb.append(s.charAt(++i));
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }


    //  Game loop
    @Override
    public void actionPerformed(ActionEvent e) {
        update();
        repaint();
    }

    void update() {
        tick++;
        updateBackground();
        updateParticles();
        if (shake > 0) shake = shake < 0.5 ? 0 : shake * 0.92;
        if (flash > 0) flash--;

        if (state == State.PLAYING && !paused) {
            frames++;

            // Move the rocket
            if (left) px -= ROCKET_SPEED;
            if (right) px += ROCKET_SPEED;
            if (up) py -= ROCKET_SPEED;
            if (down) py += ROCKET_SPEED;
            px = Math.max(30, Math.min(WIDTH - 30, px));
            py = Math.max(60, Math.min(HEIGHT - 50, py));

            // Lean into the turn
            double targetTilt = ((right ? 1 : 0) - (left ? 1 : 0)) * 0.25;
            tilt += (targetTilt - tilt) * 0.15;

            // Engine sparks
            for (int i = 0; i < 2; i++) {
                Particle p = new Particle();
                p.x = px + (rnd.nextDouble() - 0.5) * 6;
                p.y = py + 38;
                p.vx = (rnd.nextDouble() - 0.5) * 0.8 - tilt * 3;
                p.vy = 2 + rnd.nextDouble() * 2;
                p.size = 3 + rnd.nextDouble() * 3;
                p.maxLife = p.life = 12 + rnd.nextInt(10);
                p.color = rnd.nextBoolean() ? new Color(255, 160, 40) : new Color(255, 230, 120);
                particles.add(p);
            }

            // Spawn asteroids (faster and more often as time passes)
            spawnTimer++;
            if (spawnTimer >= spawnInterval) {
                spawnTimer = 0;
                spawnInterval = Math.max(14, 50 - frames / 250);
                double r = 14 + rnd.nextDouble() * 26;
                double x = r + rnd.nextDouble() * (WIDTH - 2 * r);
                double vy = 2.5 + rnd.nextDouble() * 2 + Math.min(frames / 1500.0, 4);
                asteroids.add(new Asteroid(rnd, x, r, vy));
            }

            if (moveAsteroids(true)) explode();

        } else if (state == State.GAME_OVER) {
            moveAsteroids(false);
            overTimer++;
            if (overTimer == OVER_DELAY) refreshButtons();   // now show Restart / Home
        }
    }

    // Moves every asteroid. Returns true if one hit the rocket.
    boolean moveAsteroids(boolean checkHit) {
        boolean hit = false;
        Iterator<Asteroid> it = asteroids.iterator();
        while (it.hasNext()) {
            Asteroid a = it.next();
            a.x += a.vx;
            a.y += a.vy;
            a.rot += a.rotSpeed;

            if (checkHit && circleHitsRocket(a.x, a.y, a.r * 0.8)) {
                hit = true;
            }
            if (a.y > HEIGHT + a.r * 2 || a.x < -100 || a.x > WIDTH + 100) {
                it.remove();
                if (checkHit && a.y > HEIGHT) score++;
            }
        }
        return hit;
    }

    // Rocket hitbox is a rectangle; asteroid is a circle
    boolean circleHitsRocket(double cx, double cy, double radius) {
        double l = px - 13, r = px + 13, t = py - 38, b = py + 30;
        double nearestX = Math.max(l, Math.min(cx, r));
        double nearestY = Math.max(t, Math.min(cy, b));
        double dx = cx - nearestX, dy = cy - nearestY;
        return dx * dx + dy * dy < radius * radius;
    }

    void explode() {
        newRecord = score > 0 && score > bestScore();
        overTimer = 0;
        saved = false;
        saveMessage = "";
        nameInput = lastName;
        shake = 18;
        flash = 10;
        up = down = left = right = false;
        setState(State.GAME_OVER);

        Color[] palette = {
                new Color(255, 80, 30), new Color(255, 170, 40), new Color(255, 240, 150),
                Color.WHITE, new Color(160, 160, 170)
        };
        for (int i = 0; i < 90; i++) {
            Particle p = new Particle();
            double ang = rnd.nextDouble() * Math.PI * 2;
            double spd = 1 + rnd.nextDouble() * 6;
            p.x = px;
            p.y = py;
            p.vx = Math.cos(ang) * spd;
            p.vy = Math.sin(ang) * spd;
            p.size = 3 + rnd.nextDouble() * 6;
            p.maxLife = p.life = 30 + rnd.nextInt(45);
            p.color = palette[rnd.nextInt(palette.length)];
            particles.add(p);
        }
    }

    void updateBackground() {
        double mul = 1 + Math.min(frames, 3600) / 2400.0;   // stars rush faster over time
        for (Star s : stars) {
            s.y += s.speed * mul;
            if (s.y > HEIGHT) {
                s.y = -5;
                s.x = rnd.nextInt(WIDTH);
            }
        }
        planetY += 0.15;
        if (planetY > HEIGHT + 120) {
            planetY = -120;
            planetX = 80 + rnd.nextInt(WIDTH - 160);
        }
    }

    void updateParticles() {
        Iterator<Particle> it = particles.iterator();
        while (it.hasNext()) {
            Particle p = it.next();
            p.x += p.vx;
            p.y += p.vy;
            p.life--;
            if (p.life <= 0) it.remove();
        }
    }

    //  Drawing
    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        Graphics2D g2 = (Graphics2D) g;
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

        AffineTransform original = g2.getTransform();
        g2.translate((rnd.nextDouble() - 0.5) * shake, (rnd.nextDouble() - 0.5) * shake);

        drawSpace(g2);
        if (state == State.MENU) drawMenuDecor(g2);
        for (Asteroid a : asteroids) drawAsteroid(g2, a);
        drawParticles(g2);
        if (state == State.PLAYING) drawRocket(g2, px, py, tilt);
        if (flash > 0) {
            glow(g2, px, py, 40 + (10 - flash) * 12,
                    new Color(255, 230, 180, flash * 20), new Color(255, 120, 0, 0));
        }

        g2.setTransform(original);
        drawUi(g2);
    }

    void drawUi(Graphics2D g2) {
        switch (state) {
            case MENU:
                drawMenu(g2);
                break;
            case PLAYING:
                drawHud(g2);
                if (paused) drawPause(g2);
                break;
            case GAME_OVER:
                drawHud(g2);
                if (overTimer >= OVER_DELAY) drawGameOver(g2);
                break;
            case SCORES:
                drawScores(g2);
                break;
            case HELP:
                drawHelp(g2);
                break;
            case CREDITS:
                drawCredits(g2);
                break;
        }
        for (int i = 0; i < buttons.size(); i++) {
            drawButton(g2, buttons.get(i), i == hover);
        }
    }

    // ---------- Space scenery ----------
    void drawSpace(Graphics2D g2) {
        g2.setPaint(new GradientPaint(0, 0, new Color(4, 4, 18), 0, HEIGHT, new Color(28, 10, 48)));
        g2.fillRect(-30, -30, WIDTH + 60, HEIGHT + 60);

        glow(g2, 200, 150, 260, new Color(120, 40, 160, 70), new Color(120, 40, 160, 0));
        glow(g2, 600, 430, 300, new Color(40, 80, 190, 60), new Color(40, 80, 190, 0));
        glow(g2, 420, 300, 220, new Color(190, 40, 120, 35), new Color(190, 40, 120, 0));

        for (Star s : stars) {
            int alpha = (int) (150 + 105 * Math.sin(s.phase + tick * 0.05));
            alpha = Math.max(0, Math.min(255, alpha));
            g2.setColor(new Color(s.tint.getRed(), s.tint.getGreen(), s.tint.getBlue(), alpha));
            g2.fill(new Ellipse2D.Double(s.x, s.y, s.size, s.size));
        }

        drawSun(g2, 650, 115, 55);
        drawPlanet(g2, planetX, planetY, 48);
    }

    void drawSun(Graphics2D g2, double cx, double cy, double r) {
        double pulse = 1 + 0.03 * Math.sin(tick * 0.05);
        glow(g2, cx, cy, r * 3.4 * pulse, new Color(255, 200, 90, 130), new Color(255, 120, 30, 0));
        g2.setPaint(new RadialGradientPaint(new Point2D.Double(cx, cy), (float) r,
                new float[]{0f, 0.6f, 1f},
                new Color[]{new Color(255, 255, 235), new Color(255, 215, 90), new Color(255, 140, 30)}));
        g2.fill(new Ellipse2D.Double(cx - r, cy - r, 2 * r, 2 * r));
    }

    void drawPlanet(Graphics2D g2, double cx, double cy, double r) {
        AffineTransform old = g2.getTransform();
        g2.rotate(-0.35, cx, cy);
        Ellipse2D.Double ringShape = new Ellipse2D.Double(cx - r * 1.7, cy - r * 0.45, r * 3.4, r * 0.9);
        Arc2D.Double ringFront = new Arc2D.Double(cx - r * 1.7, cy - r * 0.45, r * 3.4, r * 0.9, 180, 180, Arc2D.OPEN);
        g2.setStroke(new BasicStroke(7f));
        g2.setColor(new Color(215, 195, 160, 150));
        g2.draw(ringShape);
        g2.setTransform(old);

        g2.setPaint(new RadialGradientPaint(new Point2D.Double(cx, cy), (float) r,
                new Point2D.Double(cx + r * 0.35, cy - r * 0.35),
                new float[]{0f, 0.6f, 1f},
                new Color[]{new Color(150, 195, 255), new Color(60, 100, 200), new Color(12, 20, 65)},
                MultipleGradientPaint.CycleMethod.NO_CYCLE));
        g2.fill(new Ellipse2D.Double(cx - r, cy - r, 2 * r, 2 * r));

        g2.rotate(-0.35, cx, cy);
        g2.setStroke(new BasicStroke(7f));
        g2.setColor(new Color(215, 195, 160, 190));
        g2.draw(ringFront);
        g2.setTransform(old);
        g2.setStroke(new BasicStroke(1f));
    }

    void drawAsteroid(Graphics2D g2, Asteroid a) {
        AffineTransform old = g2.getTransform();
        g2.translate(a.x, a.y);
        g2.rotate(a.rot);

        g2.setPaint(new RadialGradientPaint(new Point2D.Double(-a.r * 0.3, -a.r * 0.3), (float) (a.r * 1.4),
                new float[]{0f, 1f},
                new Color[]{a.base.brighter(), a.base.darker().darker()}));
        g2.fill(a.shape);

        g2.setColor(new Color(0, 0, 0, 70));
        for (int i = 0; i < 3; i++) {
            g2.fill(new Ellipse2D.Double(a.cx[i] - a.cr[i], a.cy[i] - a.cr[i], a.cr[i] * 2, a.cr[i] * 2));
        }

        g2.setColor(new Color(40, 30, 25));
        g2.setStroke(new BasicStroke(1.5f));
        g2.draw(a.shape);
        g2.setTransform(old);
        g2.setStroke(new BasicStroke(1f));
    }

    void drawParticles(Graphics2D g2) {
        for (Particle p : particles) {
            double t = (double) p.life / p.maxLife;           // 1 -> 0 as it fades
            int alpha = (int) Math.max(0, Math.min(255, t * 255));
            g2.setColor(new Color(p.color.getRed(), p.color.getGreen(), p.color.getBlue(), alpha));
            double s = p.size * (0.4 + 0.6 * t);
            g2.fill(new Ellipse2D.Double(p.x - s / 2, p.y - s / 2, s, s));
        }
    }

    // The rocket is drawn around (x,y) with the nose pointing up
    void drawRocket(Graphics2D g2, double x, double y, double lean) {
        AffineTransform old = g2.getTransform();
        g2.translate(x, y);
        g2.rotate(lean);

        // Flame (flickers every frame)
        double len = 22 + rnd.nextDouble() * 16;
        Path2D.Double flame = new Path2D.Double();
        flame.moveTo(-9, 32);
        flame.quadTo(-12, 48, 0, 32 + len);
        flame.quadTo(12, 48, 9, 32);
        flame.closePath();
        g2.setColor(new Color(255, 120, 30, 220));
        g2.fill(flame);
        Path2D.Double inner = new Path2D.Double();
        inner.moveTo(-5, 32);
        inner.quadTo(-6, 42, 0, 32 + len * 0.65);
        inner.quadTo(6, 42, 5, 32);
        inner.closePath();
        g2.setColor(new Color(255, 245, 170));
        g2.fill(inner);

        // Fins
        g2.setColor(new Color(205, 45, 50));
        Path2D.Double finL = new Path2D.Double();
        finL.moveTo(-13, 4);
        finL.lineTo(-31, 38);
        finL.lineTo(-13, 30);
        finL.closePath();
        Path2D.Double finR = new Path2D.Double();
        finR.moveTo(13, 4);
        finR.lineTo(31, 38);
        finR.lineTo(13, 30);
        finR.closePath();
        g2.fill(finL);
        g2.fill(finR);

        // Body
        Path2D.Double body = new Path2D.Double();
        body.moveTo(0, -46);
        body.curveTo(20, -26, 16, 5, 14, 32);
        body.lineTo(-14, 32);
        body.curveTo(-16, 5, -20, -26, 0, -46);
        body.closePath();
        g2.setPaint(new GradientPaint(-15, 0, new Color(255, 255, 255), 15, 0, new Color(160, 168, 190)));
        g2.fill(body);

        // Red nose cone and stripe, clipped to the body shape
        Shape oldClip = g2.getClip();
        g2.clip(body);
        g2.setColor(new Color(205, 45, 50));
        g2.fillRect(-30, -50, 60, 33);
        g2.fillRect(-30, 21, 60, 5);
        g2.setClip(oldClip);

        g2.setColor(new Color(60, 65, 85));
        g2.setStroke(new BasicStroke(1.3f));
        g2.draw(body);

        // Window
        g2.setColor(new Color(60, 70, 95));
        g2.fill(new Ellipse2D.Double(-9, -11, 18, 18));
        g2.setPaint(new GradientPaint(-6, -8, new Color(150, 225, 255), 6, 6, new Color(40, 110, 200)));
        g2.fill(new Ellipse2D.Double(-7, -9, 14, 14));
        g2.setColor(new Color(255, 255, 255, 200));
        g2.fill(new Ellipse2D.Double(-4, -7, 5, 4));

        // Nozzle
        g2.setColor(new Color(70, 70, 82));
        g2.fillRect(-8, 32, 16, 5);

        g2.setTransform(old);
        g2.setStroke(new BasicStroke(1f));
    }

    // ---------- Main menu ----------
    void drawMenuDecor(Graphics2D g2) {
        // Rocket floating on the left, spinning asteroid on the right
        drawRocket(g2, 150, 340 + Math.sin(tick * 0.05) * 9, Math.sin(tick * 0.03) * 0.2);
        menuRock.rot = tick * 0.012;
        drawAsteroid(g2, menuRock);
    }

    void drawMenu(Graphics2D g2) {
        drawTitle(g2, "Akashe Uri", 125, 72);
        g2.setFont(new Font("Arial", Font.ITALIC, 18));
        centered(g2, "Time Nai Pulapain, Just Survive.", 163, new Color(170, 195, 255));

        g2.setFont(new Font("Arial", Font.PLAIN, 14));
        centered(g2, "Best score: " + bestScore(), 575, new Color(150, 165, 210));
    }

    // ---------- Pause ----------
    void drawPause(Graphics2D g2) {
        g2.setColor(new Color(0, 0, 10, 150));
        g2.fillRect(0, 0, WIDTH, HEIGHT);
        drawTitle(g2, "PAUSED", 200, 60);
        g2.setFont(new Font("Arial", Font.PLAIN, 16));
        centered(g2, "Press P or ESC to resume", 410, new Color(170, 215, 255));
    }

    // ---------- HUD ----------
    void drawHud(Graphics2D g2) {
        g2.setFont(new Font("Arial", Font.BOLD, 22));
        shadowText(g2, "Score: " + score, 18, 32, Color.WHITE);
        g2.setFont(new Font("Arial", Font.PLAIN, 16));
        shadowText(g2, "Best: " + Math.max(bestScore(), score), 18, 56, new Color(200, 210, 255));

        if (state == State.PLAYING && !paused && frames < 300) {
            int alpha = Math.min(255, (300 - frames) * 3);
            g2.setFont(new Font("Arial", Font.PLAIN, 20));
            String hint = "Arrow keys / WASD to fly   -   P to pause";
            int w = g2.getFontMetrics().stringWidth(hint);
            g2.setColor(new Color(255, 255, 255, alpha));
            g2.drawString(hint, (WIDTH - w) / 2, HEIGHT - 20);
        }
    }

    // ---------- Game over ----------
    void drawGameOver(Graphics2D g2) {
        int cx = WIDTH / 2;
        g2.setColor(new Color(0, 0, 10, 150));
        g2.fillRect(0, 0, WIDTH, HEIGHT);
        drawPanel(g2, 150, 90, 500, 410);

        g2.setFont(new Font("Arial", Font.BOLD, 40));
        centered(g2, "ROCKET DESTROYED", 150, new Color(255, 110, 70));

        g2.setFont(new Font("Arial", Font.BOLD, 30));
        centered(g2, "Score: " + score, 205, Color.WHITE);

        g2.setFont(new Font("Arial", Font.BOLD, 20));
        if (newRecord) {
            centered(g2, "NEW HIGH SCORE!", 240, new Color(255, 215, 0));
        } else {
            g2.setFont(new Font("Arial", Font.PLAIN, 18));
            centered(g2, "Best: " + bestScore(), 240, new Color(190, 205, 255));
        }

        g2.setFont(new Font("Arial", Font.PLAIN, 18));
        centered(g2, "Enter your name", 288, new Color(200, 215, 255));

        // Name box
        RoundRectangle2D.Double box = new RoundRectangle2D.Double(cx - 170, 300, 340, 46, 14, 14);
        g2.setColor(new Color(5, 8, 25, 220));
        g2.fill(box);
        g2.setStroke(new BasicStroke(2f));
        g2.setColor(saved ? new Color(90, 220, 140) : new Color(130, 170, 255));
        g2.draw(box);
        g2.setStroke(new BasicStroke(1f));

        g2.setFont(new Font("Arial", Font.BOLD, 24));
        FontMetrics fm = g2.getFontMetrics();
        int tx = cx - 170 + 16;
        int ty = 300 + (46 - fm.getHeight()) / 2 + fm.getAscent();
        g2.setColor(Color.WHITE);
        g2.drawString(nameInput, tx, ty);
        if (!saved && (tick / 30) % 2 == 0) {
            int cxp = tx + fm.stringWidth(nameInput) + 2;
            g2.setColor(new Color(170, 215, 255));
            g2.fillRect(cxp, 311, 2, 24);
        }

        g2.setFont(new Font("Arial", Font.PLAIN, 15));
        if (saved) {
            centered(g2, saveMessage, 375, new Color(120, 230, 160));
        } else {
            centered(g2, "Type your name and press ENTER to save", 372, new Color(170, 185, 230));
            centered(g2, "(your score is also saved automatically when you continue)", 392, new Color(130, 145, 190));
        }
    }

    // ---------- Scores ----------
    void drawScores(Graphics2D g2) {
        drawTitle(g2, "HIGH SCORES", 100, 52);
        drawPanel(g2, 90, 130, 620, 380);

        g2.setFont(new Font("Arial", Font.BOLD, 16));
        Color head = new Color(150, 175, 255);
        g2.setColor(head);
        drawRight(g2, "RANK", 150, 168);
        g2.drawString("NAME", 185, 168);
        drawRight(g2, "SCORE", 520, 168);
        drawRight(g2, "DATE", 685, 168);
        g2.setColor(new Color(110, 130, 220, 140));
        g2.drawLine(110, 178, 690, 178);

        if (scores.isEmpty()) {
            g2.setFont(new Font("Arial", Font.PLAIN, 22));
            centered(g2, "No scores yet. Go play a game!", 330, new Color(190, 205, 255));
            return;
        }

        Color[] medal = {new Color(255, 215, 0), new Color(215, 220, 230), new Color(205, 127, 50)};
        int rows = Math.min(10, scores.size());
        for (int i = 0; i < rows; i++) {
            ScoreEntry e = scores.get(i);
            int y = 207 + i * 30;
            if (i % 2 == 0) {
                g2.setColor(new Color(255, 255, 255, 14));
                g2.fill(new RoundRectangle2D.Double(104, y - 21, 592, 28, 10, 10));
            }
            g2.setFont(new Font("Arial", i < 3 ? Font.BOLD : Font.PLAIN, 19));
            g2.setColor(i < 3 ? medal[i] : Color.WHITE);
            drawRight(g2, "" + (i + 1), 150, y);
            g2.drawString(e.name, 185, y);
            drawRight(g2, "" + e.score, 520, y);
            g2.setFont(new Font("Arial", Font.PLAIN, 16));
            g2.setColor(new Color(190, 200, 230));
            drawRight(g2, e.date, 685, y);
        }
    }

    // ---------- Help ----------
    void drawHelp(Graphics2D g2) {
        drawTitle(g2, "HOW TO PLAY", 100, 52);
        drawPanel(g2, 80, 125, 640, 385);

        g2.setFont(new Font("Arial", Font.PLAIN, 18));
        Color text = new Color(225, 232, 255);
        centered(g2, "Pilot your rocket through deep space and dodge the asteroids.", 165, text);
        centered(g2, "Every asteroid you dodge is +1 point.", 192, text);
        centered(g2, "The longer you survive, the faster and denser they get!", 219, text);

        g2.setFont(new Font("Arial", Font.BOLD, 20));
        centered(g2, "CONTROLS", 268, new Color(255, 215, 0));

        String[][] rows = {
                {"W A S D  or  ARROW KEYS", "Move the rocket"},
                {"P  or  ESC", "Pause / resume the game"},
                {"UP / DOWN  +  ENTER", "Choose menu buttons (the mouse works too)"},
                {"ENTER  (after a crash)", "Save your score under your name"}
        };
        for (int i = 0; i < rows.length; i++) {
            int y = 305 + i * 32;
            g2.setFont(new Font("Arial", Font.BOLD, 16));
            g2.setColor(new Color(130, 200, 255));
            g2.drawString(rows[i][0], 115, y);
            g2.setFont(new Font("Arial", Font.PLAIN, 16));
            g2.setColor(Color.WHITE);
            g2.drawString(rows[i][1], 365, y);
        }

        g2.setFont(new Font("Arial", Font.ITALIC, 16));
        centered(g2, "When your rocket is destroyed, type your name and press ENTER.", 460, new Color(190, 205, 255));
        centered(g2, "Then choose RESTART to play again or HOME for the main menu.", 484, new Color(190, 205, 255));
    }

    // ---------- Credits ----------
    void drawCredits(Graphics2D g2) {
        drawTitle(g2, "CREDITS", 100, 56);
        drawPanel(g2, 150, 130, 500, 385);

        g2.setFont(new Font("Arial", Font.PLAIN, 22));
        centered(g2, "A game made by", 190, new Color(190, 205, 255));

        String[] names = {"Avijit", "Reduan", "Suraj"};
        Color[] colors = {new Color(130, 200, 255), new Color(255, 190, 120), new Color(170, 240, 170)};
        g2.setFont(new Font("Arial", Font.BOLD, 44));
        for (int i = 0; i < names.length; i++) {
            centered(g2, names[i], 262 + i * 62, colors[i]);
        }

        g2.setFont(new Font("Arial", Font.ITALIC, 16));
        centered(g2, "Built with Java Swing", 475, new Color(150, 165, 210));
    }

    // ---------- UI helpers ----------
    void drawButton(Graphics2D g2, MenuButton b, boolean hot) {
        Rectangle2D.Double r = b.r;
        RoundRectangle2D.Double shape = new RoundRectangle2D.Double(r.x, r.y, r.width, r.height, 24, 24);
        if (hot) {
            glow(g2, r.getCenterX(), r.getCenterY(), r.width * 0.8,
                    new Color(110, 150, 255, 90), new Color(110, 150, 255, 0));
        }
        if (hot) {
            g2.setPaint(new GradientPaint(0f, (float) r.y, new Color(80, 140, 255),
                    0f, (float) (r.y + r.height), new Color(115, 70, 225)));
        } else {
            g2.setPaint(new GradientPaint(0f, (float) r.y, new Color(25, 35, 85, 220),
                    0f, (float) (r.y + r.height), new Color(45, 25, 95, 220)));
        }
        g2.fill(shape);
        g2.setStroke(new BasicStroke(2f));
        g2.setColor(hot ? new Color(220, 235, 255) : new Color(120, 140, 220, 170));
        g2.draw(shape);
        g2.setStroke(new BasicStroke(1f));

        g2.setFont(new Font("Arial", Font.BOLD, 22));
        FontMetrics fm = g2.getFontMetrics();
        int tx = (int) (r.x + (r.width - fm.stringWidth(b.label)) / 2);
        int ty = (int) (r.y + (r.height - fm.getHeight()) / 2 + fm.getAscent());
        shadowText(g2, b.label, tx, ty, Color.WHITE);
    }

    void drawTitle(Graphics2D g2, String text, int y, int size) {
        g2.setFont(new Font("Arial", Font.BOLD, size));
        FontMetrics fm = g2.getFontMetrics();
        int w = fm.stringWidth(text);
        int x = (WIDTH - w) / 2;
        glow(g2, WIDTH / 2.0, y - size * 0.3, w * 0.65, new Color(90, 130, 255, 70), new Color(90, 130, 255, 0));
        g2.setColor(new Color(0, 0, 0, 170));
        g2.drawString(text, x + 3, y + 3);
        g2.setPaint(new GradientPaint(0f, (float) (y - size), new Color(255, 255, 255),
                0f, (float) y, new Color(130, 190, 255)));
        g2.drawString(text, x, y);
    }

    void drawPanel(Graphics2D g2, int x, int y, int w, int h) {
        RoundRectangle2D.Double p = new RoundRectangle2D.Double(x, y, w, h, 28, 28);
        g2.setColor(new Color(8, 10, 32, 195));
        g2.fill(p);
        g2.setStroke(new BasicStroke(2f));
        g2.setColor(new Color(110, 130, 220, 150));
        g2.draw(p);
        g2.setStroke(new BasicStroke(1f));
    }

    void glow(Graphics2D g2, double cx, double cy, double r, Color inner, Color outer) {
        g2.setPaint(new RadialGradientPaint(new Point2D.Double(cx, cy), (float) r,
                new float[]{0f, 1f}, new Color[]{inner, outer}));
        g2.fill(new Ellipse2D.Double(cx - r, cy - r, 2 * r, 2 * r));
    }

    void shadowText(Graphics2D g2, String text, int x, int y, Color c) {
        g2.setColor(new Color(0, 0, 0, 150));
        g2.drawString(text, x + 2, y + 2);
        g2.setColor(c);
        g2.drawString(text, x, y);
    }

    void centered(Graphics2D g2, String text, int y, Color c) {
        int w = g2.getFontMetrics().stringWidth(text);
        shadowText(g2, text, (WIDTH - w) / 2, y, c);
    }

    void drawRight(Graphics2D g2, String text, int xRight, int y) {
        int w = g2.getFontMetrics().stringWidth(text);
        g2.drawString(text, xRight - w, y);
    }


    @Override
    public void keyPressed(KeyEvent e) {
        int k = e.getKeyCode();

        // Game over: typing the player's name
        if (state == State.GAME_OVER) {
            if (overTimer < OVER_DELAY) return;
            if (k == KeyEvent.VK_ENTER) {
                saveScoreOnce();
            } else if (k == KeyEvent.VK_BACK_SPACE && !saved && !nameInput.isEmpty()) {
                nameInput = nameInput.substring(0, nameInput.length() - 1);
            }
            return;
        }

        // Playing
        if (state == State.PLAYING && !paused) {
            switch (k) {
                case KeyEvent.VK_LEFT:  case KeyEvent.VK_A: left = true; break;
                case KeyEvent.VK_RIGHT: case KeyEvent.VK_D: right = true; break;
                case KeyEvent.VK_UP:    case KeyEvent.VK_W: up = true; break;
                case KeyEvent.VK_DOWN:  case KeyEvent.VK_S: down = true; break;
                case KeyEvent.VK_P: case KeyEvent.VK_ESCAPE: setPaused(true); break;
            }
            return;
        }

        // Menus and the pause screen: keyboard navigation
        if (k == KeyEvent.VK_UP) {
            moveSelection(-1);
        } else if (k == KeyEvent.VK_DOWN) {
            moveSelection(1);
        } else if (k == KeyEvent.VK_ENTER || k == KeyEvent.VK_SPACE) {
            if (hover >= 0) {
                buttons.get(hover).action.run();
            } else if (buttons.size() == 1) {
                buttons.get(0).action.run();
            }
        } else if (k == KeyEvent.VK_ESCAPE || (k == KeyEvent.VK_P && paused)) {
            if (paused) setPaused(false);
            else if (state != State.MENU) setState(State.MENU);
        }
    }

    void moveSelection(int dir) {
        int n = buttons.size();
        if (n == 0) return;
        hover = (hover < 0) ? (dir > 0 ? 0 : n - 1) : (hover + dir + n) % n;
    }

    @Override
    public void keyReleased(KeyEvent e) {
        switch (e.getKeyCode()) {
            case KeyEvent.VK_LEFT:  case KeyEvent.VK_A: left = false; break;
            case KeyEvent.VK_RIGHT: case KeyEvent.VK_D: right = false; break;
            case KeyEvent.VK_UP:    case KeyEvent.VK_W: up = false; break;
            case KeyEvent.VK_DOWN:  case KeyEvent.VK_S: down = false; break;
        }
    }

    // Text typed into the name box
    @Override
    public void keyTyped(KeyEvent e) {
        if (state != State.GAME_OVER || overTimer < OVER_DELAY || saved) return;
        char c = e.getKeyChar();
        if (!Character.isISOControl(c) && nameInput.length() < MAX_NAME) {
            nameInput += c;
        }
    }


    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            JFrame frame = new JFrame("Akashe Uri");
            Main game = new Main();
            frame.add(game);
            frame.pack();
            frame.setResizable(false);
            frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
            frame.addWindowListener(new WindowAdapter() {
                @Override
                public void windowClosing(WindowEvent e) {
                    game.autoSave();    // don't lose a score if the window is closed on the game-over screen
                }
            });
            frame.setLocationRelativeTo(null);
            frame.setVisible(true);
            game.requestFocusInWindow();
        });
    }
}
