import java.awt.*;
import javax.swing.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import javax.imageio.ImageIO;
import java.util.concurrent.*;
import java.lang.management.ManagementFactory;
import com.sun.management.OperatingSystemMXBean;

public class Main {


    private final OperatingSystemMXBean osBean =
            ManagementFactory.getPlatformMXBean(OperatingSystemMXBean.class);
    private final int logicalCores = Runtime.getRuntime().availableProcessors();
    private final long totalPhysicalMemory = osBean.getTotalPhysicalMemorySize();

    private JFrame frame;
    private JFileChooser fileChooser;
    private JComboBox<String> operationBox;
    private File selectedFile;

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> new Main().createAndShowGUI());
    }

    public Main() {
        System.out.println(
                logicalCores + " logical cores, total physical memory: " + (totalPhysicalMemory / 1e9) + " GB"
        );
    }


    // GUI
    public void createAndShowGUI() {
        frame = new JFrame("Image Processing");
        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        frame.setSize(350, 240);

        fileChooser = new JFileChooser();
        fileChooser.setFileSelectionMode(JFileChooser.FILES_AND_DIRECTORIES);
        JButton selectImageButton = new JButton("Izberi Sliko/Direktorij");
        selectImageButton.addActionListener(e -> selectImage());

        String[] operations = {
                "Edge Detection", "Sharpen", "Blur",
                "Mirror Horizontal", "Mirror Vertical"
        };
        operationBox = new JComboBox<>(operations);

        JButton applyButton = new JButton("Procesiraj");
        applyButton.addActionListener(e -> applyConvolution());

        JPanel panel = new JPanel(new GridLayout(4, 1, 5, 5));
        panel.setBorder(BorderFactory.createEmptyBorder(10,10,10,10));
        panel.add(selectImageButton);
        panel.add(operationBox);
        panel.add(applyButton);

        frame.getContentPane().add(panel);
        frame.setVisible(true);
    }

    private void selectImage() {
        int returnValue = fileChooser.showOpenDialog(frame);
        if (returnValue == JFileChooser.APPROVE_OPTION) {
            selectedFile = fileChooser.getSelectedFile();
            JOptionPane.showMessageDialog(frame, "Selected: " + selectedFile.getAbsolutePath());
        }
    }

    private void applyConvolution() {
        if (selectedFile == null) {
            JOptionPane.showMessageDialog(frame, "Please select an image or folder first.", "Error", JOptionPane.ERROR_MESSAGE);
            return;
        }

        try {
            File outputDir = new File(selectedFile.getParentFile(), "processed_images"); //SAVING direktori
            if (!outputDir.exists()) {
                outputDir.mkdir();
            }

            if (selectedFile.isDirectory()) {
                File[] files = selectedFile.listFiles((dir, name) -> name.toLowerCase().endsWith(".jpg") || name.toLowerCase().endsWith(".png"));
                if (files != null) {
                    for (File file : files) {
                        processImage(file, outputDir);
                    }
                } else {
                    JOptionPane.showMessageDialog(frame, "No image files found in the folder.", "Error", JOptionPane.ERROR_MESSAGE);
                }
            } else {
                processImage(selectedFile, outputDir);
            }
        } catch (Exception e) {
            e.printStackTrace();
            JOptionPane.showMessageDialog(frame, "An error occurred while processing the images.", "Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void processImage(File imageFile, File outputDir) {
        try {
            long startTime = System.nanoTime();
            BufferedImage input = ImageIO.read(imageFile);
            if (input == null) {
                System.err.println("Failed to load: " + imageFile.getName());
                return;
            }

            String operator = (String) operationBox.getSelectedItem();
            BufferedImage output;
            switch (operator) {
                case "Edge Detection":
                    output = applyKernelParallel(
                            input,
                            new double[][] {
                                    {-1,-1,-1},
                                    {-1, 8,-1},
                                    {-1,-1,-1}
                            }
                    );
                    break;
                case "Sharpen":
                    output = applyKernelParallel(
                            input,
                            new double[][] {
                                    { 0,-1, 0},
                                    {-1, 5,-1},
                                    { 0,-1, 0}
                            }
                    );
                    break;
                case "Blur":
                    output = applyKernelParallel(
                            input,
                            new double[][] {
                                    {1/9.0,1/9.0,1/9.0},
                                    {1/9.0,1/9.0,1/9.0},
                                    {1/9.0,1/9.0,1/9.0}
                            }
                    );
                    break;
                case "Mirror Horizontal":
                    output = applyMirrorKernel(input, true);
                    break;
                case "Mirror Vertical":
                    output = applyMirrorKernel(input, false);
                    break;
                default:
                    throw new IllegalArgumentException("Invalid operation selected.");
            }

            File outFile = new File(outputDir, "out_" + imageFile.getName());
            ImageIO.write(output, "jpg", outFile);

            long duration = (System.nanoTime() - startTime) / 1_000_000;
            System.out.println(
                    imageFile.getName() + " -> " + duration + " ms"
            );
        } catch (IOException | InterruptedException e) {
            e.printStackTrace();
        }
    }

    // —— Mirror ——
    public static BufferedImage applyMirrorKernel(BufferedImage image, boolean horizontal) {
        int width = image.getWidth();
        int height = image.getHeight();
        BufferedImage outputImage = new BufferedImage(width, height, image.getType());

        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int mirroredX;
                int mirroredY;

                if (horizontal) {
                    mirroredX = width - 1 - x;
                    mirroredY = y;
                } else {
                    mirroredX = x;
                    mirroredY = height - 1 - y;
                }

                int rgb = image.getRGB(mirroredX, mirroredY);
                outputImage.setRGB(x, y, rgb);
            }
        }

        return outputImage;
    }

    // —— Parallel Kernel ——
    private BufferedImage applyKernelParallel(BufferedImage image, double[][] kernel) throws InterruptedException {
        int width = image.getWidth(), height = image.getHeight();
        BufferedImage out = new BufferedImage(width, height, image.getType());

        int size = kernel.length, off = size/2;
        int rows = height - 2 * off;

        int threads = Math.min(logicalCores, rows);

        long estimatedRAM = (long)width * height * 4L * 2; // 4 bajt × (original in buffered)
        long freeMem = osBean.getFreePhysicalMemorySize();
        if (estimatedRAM > freeMem / 2) {
            threads = Math.max(1, threads / 2);
            System.out.println("Big image,, reducing threads to " + threads);
        }

        System.out.println("Using " + threads + " threads for convolution");

        int perThread = (rows + threads - 1) / threads;

        /**
         * mutitread
         */
        ExecutorService ex = Executors.newFixedThreadPool(threads);
        CountDownLatch latch = new CountDownLatch(threads);

        for (int t = 0; t < threads; t++) {
            final int startY = off + t * perThread;
            final int endY = Math.min(off + (t + 1) * perThread, height - off);
            ex.submit(() -> {
                for (int y = startY; y < endY; y++) {
                    for (int x = off; x < width - off; x++) {
                        double rSum=0, gSum=0, bSum=0;
                        for (int i = 0; i < size; i++) {
                            for (int j = 0; j < size; j++) {
                                int px = x + i - off, py = y + j - off;
                                int rgb = image.getRGB(px, py);
                                rSum += ((rgb>>16)&0xFF) * kernel[i][j];
                                gSum += ((rgb>>8)&0xFF) * kernel[i][j];
                                bSum += (rgb &0xFF) * kernel[i][j];
                            }
                        }
                        int r = correct(rSum), g = correct(gSum), b = correct(bSum);
                        out.setRGB(x,y, (r<<16)|(g<<8)|b);
                    }
                }
                latch.countDown();
            });
        }

        ex.shutdown();
        latch.await();
        return out;
    }

    private static int correct(double v) {
        int i = (int)Math.round(v);
        if (i < 0) return 0;
        if (i > 255) return 255;
        return i;
    }
}
