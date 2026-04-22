package com.pruebas.mundocubos;

import javafx.application.Application;
import javafx.scene.*;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.ScrollEvent;
import javafx.scene.paint.Color;
import javafx.scene.paint.PhongMaterial;
import javafx.scene.shape.Box;
import javafx.scene.transform.Rotate;
import javafx.stage.Stage;

import java.util.Random;

public class Otro extends Application {

    private static final int SIZE = 50;
    private static final int BLOCK_SIZE = 20;

    private final boolean[][][] world = new boolean[SIZE][SIZE][SIZE];
    private final Group worldGroup = new Group();

    private final Rotate rotateX = new Rotate(-35, Rotate.X_AXIS);
    private final Rotate rotateY = new Rotate(45, Rotate.Y_AXIS);

    private double anchorX;
    private double anchorY;
    private double angleX = -35;
    private double angleY = 45;
    private double cameraDistance = -1200;

    private final PerspectiveCamera camera = new PerspectiveCamera(true);

    @Override
    public void start(Stage stage) {
        generateWorld();
        buildSceneGraph();

        Group root = new Group(worldGroup);
        root.getChildren().add(new AmbientLight(Color.rgb(180, 180, 180)));

        PointLight light = new PointLight(Color.WHITE);
        light.setTranslateX(-400);
        light.setTranslateY(-600);
        light.setTranslateZ(-800);
        root.getChildren().add(light);

        Scene scene = new Scene(root, 1200, 800, true);
        scene.setFill(Color.rgb(20, 25, 35));
        scene.setCamera(camera);

        camera.setNearClip(0.1);
        camera.setFarClip(10000);
        camera.setTranslateZ(cameraDistance);

        setupMouseControls(scene);

        stage.setTitle("Mundo 3D de Cubos 50x50x50");
        stage.setScene(scene);
        stage.show();
    }

    private void generateWorld() {
        Random random = new Random(7);

        for (int x = 0; x < SIZE; x++) {
            for (int z = 0; z < SIZE; z++) {
                double dx = x - SIZE / 2.0;
                double dz = z - SIZE / 2.0;

                double hills =
                        8
                                + 4 * Math.sin(dx / 4.0)
                                + 4 * Math.cos(dz / 5.0)
                                + 3 * Math.sin((dx + dz) / 6.0);

                int height = (int) Math.round(hills + random.nextInt(3) - 1);
                height = Math.max(1, Math.min(SIZE, height));

                for (int y = 0; y < height; y++) {
                    world[x][y][z] = true;
                }
            }
        }
    }

    private void buildSceneGraph() {
        worldGroup.getTransforms().addAll(rotateX, rotateY);

        for (int x = 0; x < SIZE; x++) {
            for (int y = 0; y < SIZE; y++) {
                for (int z = 0; z < SIZE; z++) {
                    if (!world[x][y][z]) {
                        continue;
                    }

                    if (isVisibleBlock(x, y, z)) {
                        Box block = new Box(BLOCK_SIZE, BLOCK_SIZE, BLOCK_SIZE);

                        block.setTranslateX((x - SIZE / 2.0) * BLOCK_SIZE);
                        block.setTranslateY((SIZE / 2.0 - y) * BLOCK_SIZE);
                        block.setTranslateZ((z - SIZE / 2.0) * BLOCK_SIZE);

                        block.setMaterial(materialForBlock(x, y, z));
                        worldGroup.getChildren().add(block);
                    }
                }
            }
        }
    }

    private boolean isVisibleBlock(int x, int y, int z) {
        return !isSolid(x + 1, y, z) ||
                !isSolid(x - 1, y, z) ||
                !isSolid(x, y + 1, z) ||
                !isSolid(x, y - 1, z) ||
                !isSolid(x, y, z + 1) ||
                !isSolid(x, y, z - 1);
    }

    private boolean isSolid(int x, int y, int z) {
        return x >= 0 && x < SIZE &&
                y >= 0 && y < SIZE &&
                z >= 0 && z < SIZE &&
                world[x][y][z];
    }

    private PhongMaterial materialForBlock(int x, int y, int z) {
        PhongMaterial grass = new PhongMaterial(Color.LIMEGREEN);
        PhongMaterial dirt = new PhongMaterial(Color.SADDLEBROWN);
        PhongMaterial stone = new PhongMaterial(Color.GRAY);
        PhongMaterial sand = new PhongMaterial(Color.KHAKI);
        PhongMaterial water = new PhongMaterial(Color.DEEPSKYBLUE);

        int topHeight = getColumnHeight(x, z) - 1;

        if (y == topHeight) {
            if (topHeight < 3) return sand;
            if (topHeight < 6) return water;
            return grass;
        }

        if (y >= topHeight - 2) {
            return dirt;
        }

        return stone;
    }

    private int getColumnHeight(int x, int z) {
        for (int y = SIZE - 1; y >= 0; y--) {
            if (world[x][y][z]) {
                return y + 1;
            }
        }
        return 0;
    }

    private void setupMouseControls(Scene scene) {
        scene.setOnMousePressed((MouseEvent e) -> {
            anchorX = e.getSceneX();
            anchorY = e.getSceneY();
        });

        scene.setOnMouseDragged((MouseEvent e) -> {
            double deltaX = e.getSceneX() - anchorX;
            double deltaY = e.getSceneY() - anchorY;

            angleY += deltaX * 0.4;
            angleX -= deltaY * 0.4;

            angleX = Math.max(-89, Math.min(89, angleX));

            rotateX.setAngle(angleX);
            rotateY.setAngle(angleY);

            anchorX = e.getSceneX();
            anchorY = e.getSceneY();
        });

        scene.setOnScroll((ScrollEvent e) -> {
            cameraDistance += e.getDeltaY() * 0.8;
            cameraDistance = Math.max(-3000, Math.min(-300, cameraDistance));
            camera.setTranslateZ(cameraDistance);
        });
    }

    public static void main(String[] args) {
        launch(args);
    }
}