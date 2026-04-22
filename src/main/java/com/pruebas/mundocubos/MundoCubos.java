package com.pruebas.mundocubos;

import javafx.animation.AnimationTimer;
import javafx.application.Application;
import javafx.geometry.Point3D;
import javafx.scene.*;
import javafx.scene.image.Image;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.PickResult;
import javafx.scene.paint.Color;
import javafx.scene.paint.PhongMaterial;
import javafx.scene.shape.Box;
import javafx.scene.transform.Rotate;
import javafx.stage.Stage;
import javafx.scene.layout.StackPane;
import javafx.scene.shape.Line;
import javafx.scene.layout.Pane;
import javafx.scene.Cursor;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;
import java.util.Scanner;


public class MundoCubos extends Application {

    private static final int SIZE = 50;              // 50 x 50 x 50
    private static final int WORLD_CELLS = SIZE * SIZE * SIZE;

    private static final double PLAYER_WIDTH = 0.6;  // en coordenadas de bloques
    private static final double PLAYER_HEIGHT = 1.8;
    private static final double GRAVITY = 12.0;
    private static final double JUMP_SPEED = 5.2;
    private static final double WALK_SPEED = 4.5;
    private static final double SPRINT_MULT = 1.7;
    private static final int MAX_BLOCK_TYPE = 6;

    private final Path worldFile = Paths.get("world.txt");

    // Mundo
    private final int[] blocks = new int[WORLD_CELLS];
    private final Map<BlockPos, Box> nodeMap = new HashMap<>();
    private final Map<Integer, PhongMaterial> materials = new HashMap<>();
    private final Group worldGroup = new Group();

    // Cámara / jugador
    private final PerspectiveCamera camera = new PerspectiveCamera(true);
    private final Rotate yawRotate = new Rotate(0, Rotate.Y_AXIS);
    private final Rotate pitchRotate = new Rotate(0, Rotate.X_AXIS);

    private double eyeX = 5.5;
    private double eyeY = 6.0;
    private double eyeZ = 5.5;

    private double velY = 0;
    private boolean onGround = false;

    private double yaw = 0;    // radianes
    private double pitch = 0;  // radianes

    // Inputs
    private boolean w, a, s, d, space, shift;
    private double lastMouseX, lastMouseY;

    // Bloque seleccionado para colocar
    private int selectedBlockType = 1;

    @Override
    public void start(Stage stage) {
        loadMaterials();

        try {
            if (Files.exists(worldFile)) {
                loadWorld(worldFile);
            } else {
                generateDefaultWorld();
                saveWorld(worldFile);
            }
        } catch (IOException ex) {
            generateDefaultWorld();
        }

        // Mundo 3D
        Group worldRoot = new Group();
        worldRoot.getChildren().add(worldGroup);

        AmbientLight ambient = new AmbientLight(Color.color(0.75, 0.75, 0.75));
        PointLight sun = new PointLight(Color.WHITE);
        sun.setTranslateX(-30);
        sun.setTranslateY(-80);
        sun.setTranslateZ(-40);
        worldRoot.getChildren().addAll(ambient, sun);

        SubScene subScene = new SubScene(worldRoot, 1280, 720, true, SceneAntialiasing.BALANCED);
        subScene.setFill(Color.SKYBLUE);
        subScene.setCamera(camera);

        camera.setNearClip(0.05);
        camera.setFarClip(500.0);
        camera.getTransforms().addAll(yawRotate, pitchRotate);
        worldGroup.setDepthTest(DepthTest.ENABLE);

        // Mira centrada
        Line h1 = new Line(-8, 0, -2, 0);
        Line h2 = new Line(2, 0, 8, 0);
        Line v1 = new Line(0, -8, 0, -2);
        Line v2 = new Line(0, 2, 0, 8);

        for (Line l : new Line[]{h1, h2, v1, v2}) {
            l.setStroke(Color.WHITE);
            l.setStrokeWidth(2);
        }

        Pane overlay = new Pane();
        overlay.setPickOnBounds(false);
        overlay.setMouseTransparent(true);
        overlay.getChildren().addAll(h1, h2, v1, v2);

        // Centrar la mira manualmente al cambiar el tamaño
        subScene.widthProperty().addListener((obs, oldV, newV) -> {
            double cx = newV.doubleValue() / 2.0;
            h1.setStartX(cx - 8); h1.setEndX(cx - 2); h1.setStartY(0); h1.setEndY(0);
            h2.setStartX(cx + 2); h2.setEndX(cx + 8); h2.setStartY(0); h2.setEndY(0);
            v1.setStartX(cx); v1.setEndX(cx); v1.setStartY(-8); v1.setEndY(-2);
            v2.setStartX(cx); v2.setEndX(cx); v2.setStartY(2); v2.setEndY(8);
        });

        subScene.heightProperty().addListener((obs, oldV, newV) -> {
            double cy = newV.doubleValue() / 2.0;
            h1.setStartY(cy); h1.setEndY(cy);
            h2.setStartY(cy); h2.setEndY(cy);
            v1.setStartY(cy - 8); v1.setEndY(cy - 2);
            v2.setStartY(cy + 2); v2.setEndY(cy + 8);
        });

        StackPane root = new StackPane(subScene, overlay);

        Scene scene = new Scene(root, 1280, 720, true, SceneAntialiasing.BALANCED);
        scene.setFill(Color.SKYBLUE);
        scene.setCursor(Cursor.NONE);

        stage.setTitle("Mundo de cubos");
        stage.setScene(scene);
        stage.show();

        // Posición inicial de la mira
        double cx = 1280 / 2.0;
        double cy = 720 / 2.0;
        h1.setStartX(cx - 8); h1.setEndX(cx - 2); h1.setStartY(cy); h1.setEndY(cy);
        h2.setStartX(cx + 2); h2.setEndX(cx + 8); h2.setStartY(cy); h2.setEndY(cy);
        v1.setStartX(cx); v1.setEndX(cx); v1.setStartY(cy - 8); v1.setEndY(cy - 2);
        v2.setStartX(cx); v2.setEndX(cx); v2.setStartY(cy + 2); v2.setEndY(cy + 8);

        scene.setOnMouseMoved(e -> {
            double dx = e.getSceneX() - lastMouseX;
            double dy = e.getSceneY() - lastMouseY;

            yaw += dx * 0.005;
            pitch = clamp(pitch - dy * 0.005, -1.45, 1.45);

            lastMouseX = e.getSceneX();
            lastMouseY = e.getSceneY();
        });

        scene.setOnMouseDragged(e -> {
            double dx = e.getSceneX() - lastMouseX;
            double dy = e.getSceneY() - lastMouseY;

            yaw += dx * 0.005;
            pitch = clamp(pitch - dy * 0.005, -1.45, 1.45);

            lastMouseX = e.getSceneX();
            lastMouseY = e.getSceneY();
        });

        scene.setOnMouseClicked(this::handleMouseClick);

        scene.setOnKeyPressed(e -> {
            switch (e.getCode()) {
                case W -> w = true;
                case A -> a = true;
                case S -> s = true;
                case D -> d = true;
                case SPACE -> {
                    space = true;
                    if (onGround) {
                        velY = JUMP_SPEED;
                        onGround = false;
                    }
                }
                case SHIFT -> shift = true;
                case DIGIT1 -> selectedBlockType = 1;
                case DIGIT2 -> selectedBlockType = 2;
                case DIGIT3 -> selectedBlockType = 3;
                case DIGIT4 -> selectedBlockType = 4;
                case DIGIT5 -> selectedBlockType = 5;
                case DIGIT6 -> selectedBlockType = 6;
                case F5 -> {
                    try {
                        saveWorld(worldFile);
                    } catch (IOException ex) {
                        ex.printStackTrace();
                    }
                }
            }
        });

        scene.setOnKeyReleased(e -> {
            switch (e.getCode()) {
                case W -> w = false;
                case A -> a = false;
                case S -> s = false;
                case D -> d = false;
                case SPACE -> space = false;
                case SHIFT -> shift = false;
            }
        });

        stage.setOnCloseRequest(e -> {
            try {
                saveWorld(worldFile);
            } catch (IOException ex) {
                ex.printStackTrace();
            }
        });

        AnimationTimer timer = new AnimationTimer() {
            private long last = 0;

            @Override
            public void handle(long now) {
                if (last == 0) {
                    last = now;
                    updateCamera();
                    return;
                }

                double dt = (now - last) / 1_000_000_000.0;
                last = now;

                updatePlayer(dt);
                updateCamera();
            }
        };
        timer.start();
    }

    private void loadMaterials() {
        materials.put(1, createMaterial("/textures/1.png"));
        materials.put(2, createMaterial("/textures/2.png"));
        materials.put(3, createMaterial("/textures/3.png"));
        materials.put(4, createMaterial("/textures/4.png"));
        materials.put(5, createMaterial("/textures/5.png"));
        materials.put(6, createMaterial("/textures/6.png"));
    }

    private PhongMaterial createMaterial(String resourcePath) {
        PhongMaterial m = new PhongMaterial(Color.WHITE);
        try (InputStream in = getClass().getResourceAsStream(resourcePath)) {
            if (in != null) {
                m.setDiffuseMap(new Image(in));
            } else {
                System.out.println("No se encontró la textura: " + resourcePath);
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return m;
    }

    // Mundo por defecto: suelo + un bloque de prueba
    private void generateDefaultWorld() {
        clearWorld();

        for (int x = 0; x < SIZE; x++) {
            for (int z = 0; z < SIZE; z++) {
                addBlock(x, 0, z, 1);
                addBlock(x, 1, z, 2);
            }
        }

        for (int x = 10; x < 15; x++) {
            for (int z = 10; z < 15; z++) {
                addBlock(x, 2, z, 3);
            }
        }

        addBlock(20, 2, 20, 4);
        addBlock(21, 2, 20, 5);
        addBlock(20, 3, 20, 5);
    }

    private void loadWorld(Path file) throws IOException {
        clearWorld();

        try (BufferedReader br = Files.newBufferedReader(file);
             Scanner sc = new Scanner(br)) {

            sc.useDelimiter("[,\\s]+");

            int i = 0;
            while (sc.hasNextInt() && i < WORLD_CELLS) {
                int id = sc.nextInt();
                if (id < 0 || id > MAX_BLOCK_TYPE) id = 0;
                blocks[i++] = id;
            }

            while (i < WORLD_CELLS) {
                blocks[i++] = 0;
            }
        }

        rebuildWorldNodes();
    }

    private void saveWorld(Path file) throws IOException {
        try (BufferedWriter bw = Files.newBufferedWriter(file)) {
            int count = 0;
            for (int y = 0; y < SIZE; y++) {
                for (int z = 0; z < SIZE; z++) {
                    for (int x = 0; x < SIZE; x++) {
                        bw.write(Integer.toString(getBlock(x, y, z)));
                        count++;
                        if (count < WORLD_CELLS) {
                            bw.write(' ');
                        }
                    }
                    bw.newLine();
                }
                bw.newLine();
            }
        }
    }

    private void clearWorld() {
        for (int i = 0; i < blocks.length; i++) {
            blocks[i] = 0;
        }
        nodeMap.clear();
        worldGroup.getChildren().clear();
    }

    private void rebuildWorldNodes() {
        worldGroup.getChildren().clear();
        nodeMap.clear();

        for (int y = 0; y < SIZE; y++) {
            for (int z = 0; z < SIZE; z++) {
                for (int x = 0; x < SIZE; x++) {
                    int id = getBlock(x, y, z);
                    if (id != 0) {
                        Box box = createBox(x, y, z, id);
                        worldGroup.getChildren().add(box);
                        nodeMap.put(new BlockPos(x, y, z), box);
                    }
                }
            }
        }
    }

    private void addBlock(int x, int y, int z, int id) {
        if (!insideBounds(x, y, z) || id < 1 || id > MAX_BLOCK_TYPE) return;
        int idx = index(x, y, z);
        if (blocks[idx] != 0) return;

        blocks[idx] = id;
        Box box = createBox(x, y, z, id);
        worldGroup.getChildren().add(box);
        nodeMap.put(new BlockPos(x, y, z), box);
    }

    private void removeBlock(int x, int y, int z) {
        if (!insideBounds(x, y, z)) return;

        int idx = index(x, y, z);
        if (blocks[idx] == 0) return;

        blocks[idx] = 0;

        BlockPos pos = new BlockPos(x, y, z);
        Box node = nodeMap.remove(pos);
        if (node != null) {
            worldGroup.getChildren().remove(node);
        }
    }

    private Box createBox(int x, int y, int z, int id) {
        Box box = new Box(1, 1, 1);
        box.setTranslateX(x + 0.5);
        box.setTranslateY(-(y + 0.5));
        box.setTranslateZ(z + 0.5);
        box.setMaterial(materials.get(id));
        box.setUserData(new BlockPos(x, y, z));
        return box;
    }

    private void handleMouseClick(MouseEvent e) {
        PickResult pr = e.getPickResult();
        Node node = pr.getIntersectedNode();

        if (!(node instanceof Box box)) {
            return;
        }

        Object data = box.getUserData();
        if (!(data instanceof BlockPos pos)) {
            return;
        }

        if (e.getButton() == MouseButton.PRIMARY) {
            removeBlock(pos.x, pos.y, pos.z);
            try {
                saveWorld(worldFile);
            } catch (IOException ex) {
                ex.printStackTrace();
            }
            return;
        }

        if (e.getButton() == MouseButton.SECONDARY) {
            Point3D hit = pr.getIntersectedPoint();
            if (hit == null) return;

            BlockPos placePos = adjacentPosition(pos, hit);

            if (insideBounds(placePos.x, placePos.y, placePos.z)
                    && getBlock(placePos.x, placePos.y, placePos.z) == 0
                    && !playerWouldIntersectCell(placePos.x, placePos.y, placePos.z)) {

                addBlock(placePos.x, placePos.y, placePos.z, selectedBlockType);
                try {
                    saveWorld(worldFile);
                } catch (IOException ex) {
                    ex.printStackTrace();
                }
            }
        }
    }

    private BlockPos adjacentPosition(BlockPos base, Point3D hitSceneCoords) {
        // Convertimos el punto de escena a coordenadas del mundo:
        // x y z de bloques; y crece hacia arriba
        double wx = hitSceneCoords.getX();
        double wy = -hitSceneCoords.getY();
        double wz = hitSceneCoords.getZ();

        // Centro del bloque actual
        double cx = base.x + 0.5;
        double cy = base.y + 0.5;
        double cz = base.z + 0.5;

        double dx = wx - cx;
        double dy = wy - cy;
        double dz = wz - cz;

        double ax = Math.abs(dx);
        double ay = Math.abs(dy);
        double az = Math.abs(dz);

        if (ax >= ay && ax >= az) {
            return new BlockPos(base.x + (dx > 0 ? 1 : -1), base.y, base.z);
        } else if (ay >= ax && ay >= az) {
            return new BlockPos(base.x, base.y + (dy > 0 ? 1 : -1), base.z);
        } else {
            return new BlockPos(base.x, base.y, base.z + (dz > 0 ? 1 : -1));
        }
    }

    private void updatePlayer(double dt) {
        double speed = WALK_SPEED * (shift ? SPRINT_MULT : 1.0);

        double forwardX = Math.sin(yaw);
        double forwardZ = -Math.cos(yaw);

        double rightX = Math.cos(yaw);
        double rightZ = Math.sin(yaw);

        double moveX = 0;
        double moveZ = 0;

        if (w) {
            moveX += forwardX;
            moveZ += forwardZ;
        }
        if (s) {
            moveX -= forwardX;
            moveZ -= forwardZ;
        }
        if (a) {
            moveX -= rightX;
            moveZ -= rightZ;
        }
        if (d) {
            moveX += rightX;
            moveZ += rightZ;
        }

        double len = Math.hypot(moveX, moveZ);
        if (len > 0) {
            moveX = (moveX / len) * speed * dt;
            moveZ = (moveZ / len) * speed * dt;
        }

        if (!collides(eyeX + moveX, eyeY, eyeZ)) {
            eyeX += moveX;
        }

        if (!collides(eyeX, eyeY, eyeZ + moveZ)) {
            eyeZ += moveZ;
        }

        velY -= GRAVITY * dt;
        double nextY = eyeY + velY * dt;

        if (!collides(eyeX, nextY, eyeZ)) {
            eyeY = nextY;
            onGround = false;
        } else {
            if (velY < 0) onGround = true;
            velY = 0;
        }

        if (eyeY < PLAYER_HEIGHT) {
            eyeY = PLAYER_HEIGHT;
            velY = 0;
            onGround = true;
        }
    }

    private void updateCamera() {
        camera.setTranslateX(eyeX);
        camera.setTranslateY(-eyeY);
        camera.setTranslateZ(eyeZ);

        yawRotate.setAngle(Math.toDegrees(yaw));
        pitchRotate.setAngle(Math.toDegrees(pitch));
    }

    // AABB del jugador:
    // x: eyeX ± ancho/2
    // y: desde eyeY - altura hasta eyeY
    // z: eyeZ ± ancho/2
    private boolean collides(double x, double y, double z) {
        double minX = x - PLAYER_WIDTH / 2.0;
        double maxX = x + PLAYER_WIDTH / 2.0;
        double minY = y - PLAYER_HEIGHT;
        double maxY = y;
        double minZ = z - PLAYER_WIDTH / 2.0;
        double maxZ = z + PLAYER_WIDTH / 2.0;

        int x0 = (int) Math.floor(minX);
        int x1 = (int) Math.floor(maxX);
        int y0 = (int) Math.floor(minY);
        int y1 = (int) Math.floor(maxY);
        int z0 = (int) Math.floor(minZ);
        int z1 = (int) Math.floor(maxZ);

        for (int yy = y0; yy <= y1; yy++) {
            for (int zz = z0; zz <= z1; zz++) {
                for (int xx = x0; xx <= x1; xx++) {
                    if (!insideBounds(xx, yy, zz)) continue;
                    if (getBlock(xx, yy, zz) == 0) continue;

                    // Bloque unidad: [xx, xx+1], [yy, yy+1], [zz, zz+1]
                    if (aabbIntersects(minX, maxX, minY, maxY, minZ, maxZ,
                            xx, xx + 1, yy, yy + 1, zz, zz + 1)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private boolean playerWouldIntersectCell(int bx, int by, int bz) {
        double minX = eyeX - PLAYER_WIDTH / 2.0;
        double maxX = eyeX + PLAYER_WIDTH / 2.0;
        double minY = eyeY - PLAYER_HEIGHT;
        double maxY = eyeY;
        double minZ = eyeZ - PLAYER_WIDTH / 2.0;
        double maxZ = eyeZ + PLAYER_WIDTH / 2.0;

        return aabbIntersects(minX, maxX, minY, maxY, minZ, maxZ,
                bx, bx + 1, by, by + 1, bz, bz + 1);
    }

    private boolean aabbIntersects(
            double minAX, double maxAX, double minAY, double maxAY, double minAZ, double maxAZ,
            double minBX, double maxBX, double minBY, double maxBY, double minBZ, double maxBZ) {

        return minAX < maxBX && maxAX > minBX
                && minAY < maxBY && maxAY > minBY
                && minAZ < maxBZ && maxAZ > minBZ;
    }

    private int index(int x, int y, int z) {
        return ((y * SIZE) + z) * SIZE + x;
    }

    private int getBlock(int x, int y, int z) {
        if (!insideBounds(x, y, z)) return 0;
        return blocks[index(x, y, z)];
    }

    private boolean insideBounds(int x, int y, int z) {
        return x >= 0 && x < SIZE
                && y >= 0 && y < SIZE
                && z >= 0 && z < SIZE;
    }

    private double clamp(double v, double min, double max) {
        return Math.max(min, Math.min(max, v));
    }

    private record BlockPos(int x, int y, int z) {}

    public static void main(String[] args) {
        launch(args);
    }
}