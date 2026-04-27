package com.pruebas.mundocubos;

import javafx.animation.AnimationTimer;
import javafx.application.Application;
import javafx.scene.*;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.image.Image;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.paint.Color;
import javafx.scene.paint.PhongMaterial;
import javafx.scene.robot.Robot;
import javafx.scene.shape.Box;
import javafx.scene.shape.DrawMode;
import javafx.scene.layout.StackPane;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.transform.Rotate;
import javafx.stage.Stage;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * Mundo de Cubos
 *
 * ═══════════════════════════════════════════════════
 *  CORRECCIONES APLICADAS
 * ═══════════════════════════════════════════════════
 *
 *  FIX 1 — Cursor siempre dentro de la ventana
 *  ────────────────────────────────────────────
 *  Se usa javafx.scene.robot.Robot para recentrar el cursor en cada evento
 *  de movimiento. Se marca con un flag (robotMoving) el evento generado por
 *  el propio Robot para ignorarlo y no acumular delta = 0.
 *
 *  FIX 2 — Bloques se colocan exactamente donde apunta la cruceta
 *  ──────────────────────────────────────────────────────────────
 *  El DDA raycast usaba  dirZ = −cos(yaw)  pero la cámara apunta en
 *  +cos(yaw) (ver FIX 3). Al unificar los signos, rayo y cruceta apuntan
 *  en la misma dirección. Además se usa la normal de la cara cruzada para
 *  calcular la celda adyacente (no la posición de impacto en pantalla).
 *
 *  FIX 3 — WASD consistente en cualquier ángulo horizontal
 *  ────────────────────────────────────────────────────────
 *  El bug raíz: con  camera.getTransforms().addAll(yawRotate, pitchRotate)
 *  el pitch giraba alrededor del EJE X GLOBAL, no del eje local de la
 *  cámara. Al rotar el yaw, el "eje X local" dejaba de coincidir con el
 *  global y el pitch producía movimiento oblicuo — de ahí la inconsistencia.
 *
 *  Solución: anidar la cámara en dos Group:
 *
 *      worldRoot ← yawGroup (Rotate Y global)
 *                      └── pitchGroup (Rotate X LOCAL = X del yawGroup)
 *                               └── camera
 *
 *  Así pitchRotate actúa sobre el eje X YA ROTADO por el yaw, exactamente
 *  como en un FPS real.  Con esta jerarquía, la dirección de visión en
 *  coordenadas de mundo es:
 *      dirX = sin(yaw)·cos(pitch)
 *      dirY = sin(pitch)            ← Y del juego (arriba = positivo)
 *      dirZ = cos(yaw)·cos(pitch)   ← sin el signo negativo del original
 *
 *  Y los vectores de movimiento horizontal:
 *      fwdX = sin(yaw),   fwdZ =  cos(yaw)
 *      rgtX = cos(yaw),   rgtZ = −sin(yaw)
 */
public class MundoCubos extends Application {

    // ── Mundo ────────────────────────────────────────────────────────────────
    private static final int SIZE           = 50;
    private static final int WORLD_CELLS    = SIZE * SIZE * SIZE;
    private static final int MAX_BLOCK_TYPE = 6;
    private static final String[] BLOCK_NAMES = {
            "", "Arena", "Piedra", "Madera", "Agua", "Lana roja", "Lana blanca"
    };

    // ── Jugador ──────────────────────────────────────────────────────────────
    private static final double PLAYER_WIDTH  = 0.6;
    private static final double PLAYER_HEIGHT = 1.8;
    private static final double GRAVITY       = 12.0;
    private static final double JUMP_SPEED    = 5.2;
    private static final double WALK_SPEED    = 4.5;
    private static final double SPRINT_MULT   = 1.7;
    private static final double FLY_SPEED     = 8.0;
    private static final double MOUSE_SENS    = 0.003;
    private static final int    REACH         = 6;

    // ── Persistencia ─────────────────────────────────────────────────────────
    private final Path worldFile = Paths.get("world.txt");
    private final ScheduledExecutorService saveExecutor =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "WorldSaver");
                t.setDaemon(true);
                return t;
            });
    private ScheduledFuture<?> saveFuture;

    // ── Datos del mundo ───────────────────────────────────────────────────────
    private final int[]                       blocks     = new int[WORLD_CELLS];
    private final Map<BlockPos, Box>          nodeMap    = new HashMap<>();
    private final Map<Integer, PhongMaterial> materials  = new HashMap<>();
    private final Group                       worldGroup = new Group();

    // ── Highlight ─────────────────────────────────────────────────────────────
    private final Box highlightBox = new Box(1.04, 1.04, 1.04);

    // ── FIX 3: jerarquía de grupos para rotación FPS correcta ────────────────
    //
    //   worldRoot
    //     └─ yawGroup    ← Rotate(yaw, Y_GLOBAL)  → gira la cámara izq/der
    //          └─ pitchGroup  ← Rotate(pitch, X_LOCAL) → arriba/abajo sobre
    //               └─ camera                            el eje YA rotado
    //
    private final Group  yawGroup   = new Group();
    private final Group  pitchGroup = new Group();
    private final Rotate yawRot     = new Rotate(0, Rotate.Y_AXIS);
    private final Rotate pitchRot   = new Rotate(0, Rotate.X_AXIS);
    private final PerspectiveCamera camera = new PerspectiveCamera(true);

    // ── Estado del jugador ────────────────────────────────────────────────────
    private double eyeX = 5.5, eyeY = 6.0, eyeZ = 5.5;
    private double velY = 0;
    private boolean onGround = false;
    private boolean flying   = false;

    private double yaw = 0, pitch = 0;   // radianes

    // ── Entradas ──────────────────────────────────────────────────────────────
    private boolean w, a, s, d, space, shift;
    private int     selectedBlockType = 1;

    // ── HUD ───────────────────────────────────────────────────────────────────
    private Canvas hud;

    // ── FIX 1: Robot para anclar el cursor ────────────────────────────────────
    private Robot   robot;
    private Stage   primaryStage;
    /** Evita procesar el evento que genera el propio Robot al recentrar. */
    private boolean robotMoving = false;

    // ════════════════════════════════════════════════════════════════════════
    //  start()
    // ════════════════════════════════════════════════════════════════════════

    @Override
    public void start(Stage stage) {
        this.primaryStage = stage;
        this.robot        = new Robot();

        loadMaterials();
        setupHighlight();

        try {
            if (Files.exists(worldFile)) loadWorld(worldFile);
            else { generateDefaultWorld(); saveWorldNow(); }
        } catch (IOException ex) { generateDefaultWorld(); }

        // ── Iluminación ──────────────────────────────────────────────────────
        AmbientLight ambient = new AmbientLight(Color.color(0.7, 0.7, 0.7));
        PointLight   sun     = new PointLight(Color.WHITE);
        sun.setTranslateX(-30); sun.setTranslateY(-80); sun.setTranslateZ(-40);

        // ── FIX 3: cámara anidada en grupos ──────────────────────────────────
        pitchGroup.getTransforms().add(pitchRot);
        pitchGroup.getChildren().add(camera);

        yawGroup.getTransforms().add(yawRot);
        yawGroup.getChildren().add(pitchGroup);

        Group worldRoot = new Group(worldGroup, yawGroup, ambient, sun);

        camera.setNearClip(0.05);
        camera.setFarClip(500.0);
        worldGroup.setDepthTest(DepthTest.ENABLE);

        SubScene sub = new SubScene(worldRoot, 1280, 720, true, SceneAntialiasing.BALANCED);
        sub.setFill(Color.SKYBLUE);
        sub.setCamera(camera);

        // ── HUD canvas (cruceta incluida) ─────────────────────────────────────
        hud = new Canvas(1280, 720);
        hud.setMouseTransparent(true);
        sub.widthProperty().addListener((o, ov, nv)  -> hud.setWidth(nv.doubleValue()));
        sub.heightProperty().addListener((o, ov, nv) -> hud.setHeight(nv.doubleValue()));

        StackPane root  = new StackPane(sub, hud);
        Scene     scene = new Scene(root, 1280, 720, true, SceneAntialiasing.BALANCED);
        scene.setFill(Color.SKYBLUE);
        scene.setCursor(javafx.scene.Cursor.NONE);

        stage.setTitle("Presiona Windows para salir");
        stage.setResizable(false);
        stage.setScene(scene);
        stage.show();

        centerCursor();

        // ── Eventos ───────────────────────────────────────────────────────────
        scene.setOnMouseMoved(this::onMouseMove);
        scene.setOnMouseDragged(this::onMouseMove);
        scene.setOnMouseClicked(this::onMouseClick);

        scene.setOnScroll(e -> {
            int dir = e.getDeltaY() > 0 ? -1 : 1;
            selectedBlockType = ((selectedBlockType - 1 + dir + MAX_BLOCK_TYPE) % MAX_BLOCK_TYPE) + 1;
        });

        scene.setOnKeyPressed(e -> {
            switch (e.getCode()) {
                case W     -> w = true;
                case A     -> a = true;
                case S     -> s = true;
                case D     -> d = true;
                case SHIFT -> shift = true;
                case SPACE -> {
                    space = true;
                    if (!flying && onGround) { velY = JUMP_SPEED; onGround = false; }
                }
                case F      -> flying = !flying;
                case DIGIT1 -> selectedBlockType = 1;
                case DIGIT2 -> selectedBlockType = 2;
                case DIGIT3 -> selectedBlockType = 3;
                case DIGIT4 -> selectedBlockType = 4;
                case DIGIT5 -> selectedBlockType = 5;
                case DIGIT6 -> selectedBlockType = 6;
                case F5     -> scheduleSave();
                default -> {}
            }
        });

        scene.setOnKeyReleased(e -> {
            switch (e.getCode()) {
                case W     -> w     = false;
                case A     -> a     = false;
                case S     -> s     = false;
                case D     -> d     = false;
                case SPACE -> space = false;
                case SHIFT -> shift = false;
                default -> {}
            }
        });

        stage.setOnCloseRequest(e -> {
            try { saveWorldNow(); } catch (IOException ex) { ex.printStackTrace(); }
            saveExecutor.shutdownNow();
        });

        // ── Game loop ─────────────────────────────────────────────────────────
        AnimationTimer timer = new AnimationTimer() {
            private long last = 0;
            @Override public void handle(long now) {
                if (last == 0) { last = now; updateCamera(); return; }
                double dt = Math.min((now - last) / 1_000_000_000.0, 0.05);
                last = now;
                updatePlayer(dt);
                updateCamera();
                updateHighlight();
                drawHUD();
            }
        };
        timer.start();
    }

    // ════════════════════════════════════════════════════════════════════════
    //  FIX 1 — CURSOR ANCLADO
    // ════════════════════════════════════════════════════════════════════════

    /** Coordenadas de pantalla del centro exacto de la ventana. */
    private double winCX() { return primaryStage.getX() + primaryStage.getWidth()  / 2.0; }
    private double winCY() { return primaryStage.getY() + primaryStage.getHeight() / 2.0; }

    private void centerCursor() {
        robotMoving = true;
        robot.mouseMove(winCX(), winCY());
    }

    private void onMouseMove(MouseEvent e) {
        // Evento causado por el propio Robot → ignorar
        if (robotMoving) { robotMoving = false; return; }
        if (!primaryStage.isFocused()) return;

        double dx = e.getScreenX() - winCX();
        double dy = e.getScreenY() - winCY();

        // Umbral para ignorar micro-temblores residuales del Robot
        if (Math.abs(dx) < 1.0 && Math.abs(dy) < 1.0) return;

        yaw   += dx * MOUSE_SENS;
        pitch  = clamp(pitch - dy * MOUSE_SENS, -1.45, 1.45);

        centerCursor();
    }

    // ════════════════════════════════════════════════════════════════════════
    //  FIX 2 + FIX 3 — DDA RAYCAST con dirección corregida
    //
    //  La dirección del rayo coincide EXACTAMENTE con la dirección en la
    //  que apunta la cámara (calculada en FIX 3):
    //      dirX = sin(yaw) · cos(pitch)
    //      dirY = sin(pitch)                 ← Y de juego (arriba +)
    //      dirZ = cos(yaw) · cos(pitch)      ← sin el signo negativo
    //
    //  La cara cruzada al entrar en el bloque determina la celda adyacente
    //  (no se usa el punto de impacto en pantalla).
    // ════════════════════════════════════════════════════════════════════════

    private record RayHit(BlockPos solid, BlockPos adjacent) {}

    private RayHit raycast() {
        // FIX 2 + FIX 3: dirección correcta, coherente con la cámara anidada
        double dirX =  Math.sin(yaw) * Math.cos(pitch);
        double dirY =  Math.sin(pitch);               // Y de juego: arriba = +
        double dirZ =  Math.cos(yaw) * Math.cos(pitch); // FIX: era -Math.cos(yaw)

        // Origen en coordenadas de juego (Y crece hacia arriba)
        double ox = eyeX, oy = eyeY - 0.05, oz = eyeZ;

        int bx = (int) Math.floor(ox);
        int by = (int) Math.floor(oy);
        int bz = (int) Math.floor(oz);

        int stepX = dirX >= 0 ? 1 : -1;
        int stepY = dirY >= 0 ? 1 : -1;
        int stepZ = dirZ >= 0 ? 1 : -1;

        double tMaxX = tMax(ox, bx, stepX, dirX);
        double tMaxY = tMax(oy, by, stepY, dirY);
        double tMaxZ = tMax(oz, bz, stepZ, dirZ);

        double tDX = dirX != 0 ? 1.0 / Math.abs(dirX) : Double.MAX_VALUE;
        double tDY = dirY != 0 ? 1.0 / Math.abs(dirY) : Double.MAX_VALUE;
        double tDZ = dirZ != 0 ? 1.0 / Math.abs(dirZ) : Double.MAX_VALUE;

        // Normal de la última cara cruzada (determina celda adyacente)
        int faceX = 0, faceY = 0, faceZ = 0;

        for (int i = 0; i < REACH * 6; i++) {
            if (insideBounds(bx, by, bz) && getBlock(bx, by, bz) != 0) {
                return new RayHit(
                        new BlockPos(bx, by, bz),
                        new BlockPos(bx + faceX, by + faceY, bz + faceZ)
                );
            }

            // Avanzar por el eje cuyo plano está más cerca
            if (tMaxX < tMaxY && tMaxX < tMaxZ) {
                if (tMaxX > REACH) break;
                faceX = -stepX; faceY = 0; faceZ = 0;
                bx += stepX; tMaxX += tDX;
            } else if (tMaxY < tMaxZ) {
                if (tMaxY > REACH) break;
                faceX = 0; faceY = -stepY; faceZ = 0;
                by += stepY; tMaxY += tDY;
            } else {
                if (tMaxZ > REACH) break;
                faceX = 0; faceY = 0; faceZ = -stepZ;
                bz += stepZ; tMaxZ += tDZ;
            }
        }
        return null;
    }

    /** Distancia t al primer límite de celda en un eje. */
    private double tMax(double origin, int cell, int step, double dir) {
        if (dir == 0) return Double.MAX_VALUE;
        double border = step > 0 ? cell + 1 : cell;
        return (border - origin) / dir;   // dir ya tiene el signo correcto
    }

    // ════════════════════════════════════════════════════════════════════════
    //  HIGHLIGHT
    // ════════════════════════════════════════════════════════════════════════

    private void setupHighlight() {
        PhongMaterial m = new PhongMaterial();
        m.setDiffuseColor(Color.color(0, 0, 0, 0.01));
        highlightBox.setMaterial(m);
        highlightBox.setDrawMode(DrawMode.LINE);
        highlightBox.setVisible(false);
        worldGroup.getChildren().add(highlightBox);
    }

    private void updateHighlight() {
        RayHit hit = raycast();
        if (hit == null) {
            highlightBox.setVisible(false);
            return;
        }
        BlockPos p = hit.solid();
        highlightBox.setTranslateX(p.x + 0.5);
        highlightBox.setTranslateY(-(p.y + 0.5));
        highlightBox.setTranslateZ(p.z + 0.5);
        highlightBox.setVisible(true);
    }

    // ════════════════════════════════════════════════════════════════════════
    //  HUD  (cruceta dibujada en el centro exacto del canvas)
    // ════════════════════════════════════════════════════════════════════════

    private void drawHUD() {
        GraphicsContext gc = hud.getGraphicsContext2D();
        double W = hud.getWidth(), H = hud.getHeight();
        gc.clearRect(0, 0, W, H);

        // ── Cruceta — siempre en el centro geométrico del canvas ─────────────
        double cx = W / 2.0, cy = H / 2.0;
        gc.setStroke(Color.color(1, 1, 1, 0.9));
        gc.setLineWidth(2);
        gc.strokeLine(cx - 8, cy,     cx - 2, cy);
        gc.strokeLine(cx + 2, cy,     cx + 8, cy);
        gc.strokeLine(cx,     cy - 8, cx,     cy - 2);
        gc.strokeLine(cx,     cy + 2, cx,     cy + 8);

        // ── Hotbar ────────────────────────────────────────────────────────────
        final double SLOT = 46;
        double barW = SLOT * MAX_BLOCK_TYPE;
        double barX = (W - barW) / 2.0;
        double barY = H - SLOT - 10;

        for (int i = 1; i <= MAX_BLOCK_TYPE; i++) {
            boolean sel = (i == selectedBlockType);
            double sx = barX + (i - 1) * SLOT;
            gc.setFill(Color.color(0, 0, 0, sel ? 0.75 : 0.40));
            gc.fillRoundRect(sx + 2, barY + 2, SLOT - 4, SLOT - 4, 5, 5);
            if (sel) {
                gc.setStroke(Color.WHITE); gc.setLineWidth(2);
                gc.strokeRoundRect(sx + 2, barY + 2, SLOT - 4, SLOT - 4, 5, 5);
            }
            gc.setFill(sel ? Color.YELLOW : Color.LIGHTGRAY);
            gc.setFont(Font.font("System", FontWeight.BOLD, 11));
            gc.fillText(String.valueOf(i), sx + 8, barY + 16);
        }

        // ── Nombre del bloque ─────────────────────────────────────────────────
        String name = selectedBlockType < BLOCK_NAMES.length
                ? BLOCK_NAMES[selectedBlockType] : "Bloque " + selectedBlockType;
        gc.setFont(Font.font("System", 13));
        double tw = name.length() * 7.5;
        double lx = (W - tw - 12) / 2.0, ly = barY - 24;
        gc.setFill(Color.color(0, 0, 0, 0.55));
        gc.fillRoundRect(lx, ly, tw + 12, 18, 4, 4);
        gc.setFill(Color.WHITE);
        gc.fillText(name, lx + 6, ly + 13);

        // ── Badges de estado ──────────────────────────────────────────────────
        double by2 = 10;
        if (flying)          by2 = badge(gc, 10, by2, "✈  Vuelo",  Color.LIGHTBLUE);
        if (shift && !flying) badge(gc, 10, by2, "⚡ Sprint", Color.LIGHTYELLOW);
    }

    private double badge(GraphicsContext gc, double x, double y, String txt, Color col) {
        gc.setFont(Font.font("System", FontWeight.BOLD, 12));
        double tw = txt.length() * 7.0;
        gc.setFill(Color.color(0, 0, 0, 0.55));
        gc.fillRoundRect(x, y, tw + 14, 22, 5, 5);
        gc.setFill(col);
        gc.fillText(txt, x + 7, y + 15);
        return y + 26;
    }

    // ════════════════════════════════════════════════════════════════════════
    //  INTERACCIÓN CON EL MUNDO
    // ════════════════════════════════════════════════════════════════════════

    private void onMouseClick(MouseEvent e) {
        RayHit hit = raycast();
        if (hit == null) return;

        if (e.getButton() == MouseButton.PRIMARY) {
            removeBlock(hit.solid().x, hit.solid().y, hit.solid().z);
            scheduleSave();

        } else if (e.getButton() == MouseButton.SECONDARY) {
            BlockPos adj = hit.adjacent();
            if (insideBounds(adj.x, adj.y, adj.z)
                    && getBlock(adj.x, adj.y, adj.z) == 0
                    && !playerIntersects(adj.x, adj.y, adj.z)) {
                addBlock(adj.x, adj.y, adj.z, selectedBlockType);
                scheduleSave();
            }
        }
    }

    // ════════════════════════════════════════════════════════════════════════
    //  FIX 3 — FÍSICA: vectores de movimiento corregidos
    //
    //  La dirección "adelante" de la cámara (en el plano horizontal) es:
    //      fwdX = sin(yaw),   fwdZ =  cos(yaw)   ← era −cos(yaw)
    //  La dirección "derecha":
    //      rgtX = cos(yaw),   rgtZ = −sin(yaw)   ← era +sin(yaw)
    //
    //  Derivación: la cámara mira hacia (sin(yaw)·cos(p), …, cos(yaw)·cos(p))
    //  en el espacio de juego (ver jerarquía de grupos). Proyectando al plano
    //  horizontal (ignorando Y) y normalizando se obtienen estos vectores.
    // ════════════════════════════════════════════════════════════════════════

    private void updatePlayer(double dt) {
        double speed = flying ? FLY_SPEED : WALK_SPEED * (shift ? SPRINT_MULT : 1.0);

        // FIX 3: signos corregidos para coincidir con la jerarquía de cámara
        double fwdX =  Math.sin(yaw);
        double fwdZ =  Math.cos(yaw);   // era: −Math.cos(yaw)
        double rgtX =  Math.cos(yaw);
        double rgtZ = -Math.sin(yaw);   // era: +Math.sin(yaw)

        double mx = 0, mz = 0;
        if (w) { mx += fwdX; mz += fwdZ; }
        if (s) { mx -= fwdX; mz -= fwdZ; }
        if (a) { mx -= rgtX; mz -= rgtZ; }
        if (d) { mx += rgtX; mz += rgtZ; }

        double len = Math.hypot(mx, mz);
        if (len > 1e-9) { mx = mx / len * speed * dt; mz = mz / len * speed * dt; }

        if (flying) {
            double my = 0;
            if (space) my += FLY_SPEED * dt;
            if (shift) my -= FLY_SPEED * dt;

            if (!collides(eyeX + mx, eyeY,      eyeZ     )) eyeX += mx;
            if (!collides(eyeX,      eyeY,      eyeZ + mz)) eyeZ += mz;
            if (!collides(eyeX,      eyeY + my, eyeZ     )) eyeY += my;
            velY = 0;
        } else {
            if (!collides(eyeX + mx, eyeY, eyeZ     )) eyeX += mx;
            if (!collides(eyeX,      eyeY, eyeZ + mz)) eyeZ += mz;

            velY -= GRAVITY * dt;
            double nextY = eyeY + velY * dt;
            if (!collides(eyeX, nextY, eyeZ)) {
                eyeY = nextY; onGround = false;
            } else {
                if (velY < 0) onGround = true;
                velY = 0;
            }
            if (eyeY < PLAYER_HEIGHT) { eyeY = PLAYER_HEIGHT; velY = 0; onGround = true; }
        }
    }

    private void updateCamera() {
        // Posición del ojo: mueve el yawGroup (que contiene pitchGroup y la cámara)
        yawGroup.setTranslateX(eyeX);
        yawGroup.setTranslateY(-eyeY);   // Y invertida: arriba en juego = −Y en JavaFX
        yawGroup.setTranslateZ(eyeZ);

        yawRot.setAngle(Math.toDegrees(yaw));
        pitchRot.setAngle(Math.toDegrees(pitch)); // gira sobre el eje X LOCAL (ya rotado)
    }

    // ════════════════════════════════════════════════════════════════════════
    //  COLISIONES (AABB)
    // ════════════════════════════════════════════════════════════════════════

    private boolean collides(double x, double y, double z) {
        double x0 = x - PLAYER_WIDTH/2, x1 = x + PLAYER_WIDTH/2;
        double y0 = y - PLAYER_HEIGHT,  y1 = y;
        double z0 = z - PLAYER_WIDTH/2, z1 = z + PLAYER_WIDTH/2;

        for (int yy = (int)Math.floor(y0); yy <= (int)Math.floor(y1); yy++)
            for (int zz = (int)Math.floor(z0); zz <= (int)Math.floor(z1); zz++)
                for (int xx = (int)Math.floor(x0); xx <= (int)Math.floor(x1); xx++)
                    if (insideBounds(xx,yy,zz) && getBlock(xx,yy,zz) != 0
                            && aabb(x0,x1,y0,y1,z0,z1, xx,xx+1,yy,yy+1,zz,zz+1))
                        return true;
        return false;
    }

    private boolean playerIntersects(int bx, int by, int bz) {
        return aabb(eyeX-PLAYER_WIDTH/2, eyeX+PLAYER_WIDTH/2,
                eyeY-PLAYER_HEIGHT,  eyeY,
                eyeZ-PLAYER_WIDTH/2, eyeZ+PLAYER_WIDTH/2,
                bx, bx+1, by, by+1, bz, bz+1);
    }

    private boolean aabb(double ax0,double ax1, double ay0,double ay1, double az0,double az1,
                         double bx0,double bx1, double by0,double by1, double bz0,double bz1) {
        return ax0<bx1&&ax1>bx0 && ay0<by1&&ay1>by0 && az0<bz1&&az1>bz0;
    }

    // ════════════════════════════════════════════════════════════════════════
    //  GESTIÓN DE BLOQUES  (oclusión de caras expuestas)
    // ════════════════════════════════════════════════════════════════════════

    private void generateDefaultWorld() {
        clearWorld();
        for (int x = 0; x < SIZE; x++)
            for (int z = 0; z < SIZE; z++) {
                addBlock(x, 0, z, 1);
                addBlock(x, 1, z, 2);
            }
        for (int x = 10; x < 15; x++)
            for (int z = 10; z < 15; z++) addBlock(x, 2, z, 3);
        addBlock(20, 2, 20, 4);
        addBlock(21, 2, 20, 5);
        addBlock(20, 3, 20, 5);
    }

    private void clearWorld() {
        Arrays.fill(blocks, 0);
        nodeMap.clear();
        worldGroup.getChildren().clear();
        worldGroup.getChildren().add(highlightBox);
    }

    private void rebuildWorldNodes() {
        worldGroup.getChildren().clear();
        worldGroup.getChildren().add(highlightBox);
        nodeMap.clear();
        for (int y = 0; y < SIZE; y++)
            for (int z = 0; z < SIZE; z++)
                for (int x = 0; x < SIZE; x++) {
                    int id = getBlock(x, y, z);
                    if (id != 0 && hasExposedFace(x, y, z)) {
                        Box box = makeBox(x, y, z, id);
                        worldGroup.getChildren().add(box);
                        nodeMap.put(new BlockPos(x, y, z), box);
                    }
                }
    }

    private boolean hasExposedFace(int x, int y, int z) {
        return getBlock(x-1,y,z)==0 || getBlock(x+1,y,z)==0
                || getBlock(x,y-1,z)==0 || getBlock(x,y+1,z)==0
                || getBlock(x,y,z-1)==0 || getBlock(x,y,z+1)==0;
    }

    private void addBlock(int x, int y, int z, int id) {
        if (!insideBounds(x,y,z) || id < 1 || id > MAX_BLOCK_TYPE) return;
        if (blocks[index(x,y,z)] != 0) return;
        blocks[index(x,y,z)] = id;
        Box box = makeBox(x, y, z, id);
        worldGroup.getChildren().add(box);
        nodeMap.put(new BlockPos(x,y,z), box);
    }

    private void removeBlock(int x, int y, int z) {
        if (!insideBounds(x,y,z)) return;
        if (blocks[index(x,y,z)] == 0) return;
        blocks[index(x,y,z)] = 0;

        Box node = nodeMap.remove(new BlockPos(x,y,z));
        if (node != null) worldGroup.getChildren().remove(node);

        int[][] dirs = {{-1,0,0},{1,0,0},{0,-1,0},{0,1,0},{0,0,-1},{0,0,1}};
        for (int[] d : dirs) {
            int nx=x+d[0], ny=y+d[1], nz=z+d[2];
            if (!insideBounds(nx,ny,nz)) continue;
            int nid = getBlock(nx,ny,nz);
            if (nid == 0) continue;
            BlockPos np = new BlockPos(nx,ny,nz);
            if (!nodeMap.containsKey(np)) {
                Box nb = makeBox(nx, ny, nz, nid);
                worldGroup.getChildren().add(nb);
                nodeMap.put(np, nb);
            }
        }
    }

    private Box makeBox(int x, int y, int z, int id) {
        Box box = new Box(1, 1, 1);
        box.setTranslateX(x + 0.5);
        box.setTranslateY(-(y + 0.5));
        box.setTranslateZ(z + 0.5);
        box.setMaterial(materials.get(id));
        box.setUserData(new BlockPos(x, y, z));
        return box;
    }

    // ════════════════════════════════════════════════════════════════════════
    //  MATERIALES
    // ════════════════════════════════════════════════════════════════════════

    private void loadMaterials() {
        for (int i = 1; i <= MAX_BLOCK_TYPE; i++)
            materials.put(i, createMaterial("/textures/" + i + ".png"));
    }

    private PhongMaterial createMaterial(String path) {
        PhongMaterial m = new PhongMaterial(Color.WHITE);
        try (var in = getClass().getResourceAsStream(path)) {
            if (in != null) m.setDiffuseMap(new Image(in));
            else System.err.println("Textura no encontrada: " + path);
        } catch (Exception e) { e.printStackTrace(); }
        return m;
    }

    // ════════════════════════════════════════════════════════════════════════
    //  CARGA / GUARDADO
    // ════════════════════════════════════════════════════════════════════════

    private void loadWorld(Path file) throws IOException {
        clearWorld();
        try (var br = Files.newBufferedReader(file);
             var sc = new java.util.Scanner(br)) {
            sc.useDelimiter("[,\\s]+");
            int i = 0;
            while (sc.hasNextInt() && i < WORLD_CELLS) {
                int id = sc.nextInt();
                if (id < 0 || id > MAX_BLOCK_TYPE) id = 0;
                blocks[i++] = id;
            }
            while (i < WORLD_CELLS) blocks[i++] = 0;
        }
        rebuildWorldNodes();
    }

    private void scheduleSave() {
        if (saveFuture != null && !saveFuture.isDone()) saveFuture.cancel(false);
        saveFuture = saveExecutor.schedule(() -> {
            try { saveWorldNow(); } catch (IOException e) { e.printStackTrace(); }
        }, 2, TimeUnit.SECONDS);
    }

    private void saveWorldNow() throws IOException {
        int[] snap = Arrays.copyOf(blocks, blocks.length);
        try (var bw = Files.newBufferedWriter(worldFile)) {
            int count = 0;
            for (int y = 0; y < SIZE; y++) {
                for (int z = 0; z < SIZE; z++) {
                    for (int x = 0; x < SIZE; x++) {
                        bw.write(Integer.toString(snap[index(x,y,z)]));
                        if (++count < WORLD_CELLS) bw.write(' ');
                    }
                    bw.newLine();
                }
                bw.newLine();
            }
        }
    }

    // ════════════════════════════════════════════════════════════════════════
    //  UTILIDADES
    // ════════════════════════════════════════════════════════════════════════

    private int     index(int x,int y,int z)        { return ((y*SIZE)+z)*SIZE+x; }
    private int     getBlock(int x,int y,int z)     { return insideBounds(x,y,z) ? blocks[index(x,y,z)] : 0; }
    private boolean insideBounds(int x,int y,int z) { return x>=0&&x<SIZE&&y>=0&&y<SIZE&&z>=0&&z<SIZE; }
    private double  clamp(double v,double lo,double hi){ return Math.max(lo,Math.min(hi,v)); }

    private record BlockPos(int x, int y, int z) {}

    public static void main(String[] args) { launch(args); }
}