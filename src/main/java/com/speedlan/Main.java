package com.speedlan;

import net.jpountz.lz4.LZ4Compressor;
import net.jpountz.lz4.LZ4Factory;
import net.jpountz.lz4.LZ4FastDecompressor;

import java.io.*;
import java.nio.file.*;
import java.util.Arrays;
import java.util.*;

public class Main {
    private static final Path COMPRESSED_DIR = Paths.get("..", "Compressed");
    private static final Set<String> VIDEO_EXTENSIONS = Set.of(
            "mp4", "avi", "mkv", "mov", "wmv", "flv", "webm", "m4v", "mpg", "mpeg"
    );
    private static final Set<String> IMAGE_EXTENSIONS = Set.of(
            "jpg", "jpeg", "png", "gif", "bmp", "webp", "tiff", "tif"
    );

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            printUsage();
            return;
        }

        String command = args[0];
        String inputPath = args[1];

        try {
            Files.createDirectories(COMPRESSED_DIR);

            switch (command.toLowerCase()) {
                case "compress" -> compressFile(inputPath);
                case "decompress" -> decompressFile(inputPath);
                default -> {
                    System.err.println("Unknown command: " + command);
                    printUsage();
                }
            }
        } catch (Exception e) {
            System.err.println("Error: " + e.getMessage());
            e.printStackTrace();
        }
    }

    private static void printUsage() {
        System.out.println("Usage: java -jar compression-engine.jar <command> <filename>");
        System.out.println("Commands:");
        System.out.println("  compress   <file>   - Compress a file");
        System.out.println("  decompress <file>  - Decompress a file from ../Compressed folder");
    }

    private static void compressFile(String inputPath) throws Exception {
        Path filePath = Paths.get(inputPath);
        if (!Files.exists(filePath)) {
            throw new FileNotFoundException("File not found: " + inputPath);
        }

        String extension = getFileExtension(filePath);
        String fileName = filePath.getFileName().toString();
        Path outputPath = COMPRESSED_DIR.resolve(fileName + ".compressed");

        CompressionAlgorithm algorithm = determineAlgorithm(extension);
        System.out.println("Using algorithm: " + algorithm.name() + " for " + extension + " file");

        long startTime = System.nanoTime();
        
        switch (algorithm) {
            case LZ4 -> compressWithLZ4(filePath, outputPath);
            case JXL -> {
                try {
                    convertToJXL(filePath, COMPRESSED_DIR.resolve(fileName + ".jxl"));
                    outputPath = COMPRESSED_DIR.resolve(fileName + ".jxl");
                } catch (IOException e) {
                    if (e.getMessage().contains("not found or not installed")) {
                        System.out.println("JPEG XL not available - skipping image file");
                        return;
                    }
                    throw e;
                }
            }
            case NONE -> {
                System.out.println("Video file - no compression applied, copying as-is");
                Files.copy(filePath, outputPath, StandardCopyOption.REPLACE_EXISTING);
            }
        }
        
        long endTime = System.nanoTime();
        double durationSeconds = (endTime - startTime) / 1_000_000_000.0;
        double durationMs = (endTime - startTime) / 1_000_000.0;

        System.out.printf("Compression time: %.3f seconds (%.2f ms)%n", durationSeconds, durationMs);
        System.out.println("Compressed file saved to: " + outputPath.toAbsolutePath());
    }

    private static void decompressFile(String inputPath) throws Exception {
        Path compressedFile = COMPRESSED_DIR.resolve(inputPath);
        if (!Files.exists(compressedFile)) {
            throw new FileNotFoundException("Compressed file not found in ../Compressed: " + inputPath);
        }

        String fileName = inputPath;
        boolean isLz4Compressed = inputPath.endsWith(".compressed");
        
        if (isLz4Compressed) {
            String originalName = inputPath.replace(".compressed", "");
            Path outputPath = Paths.get(originalName);
            decompressLZ4(compressedFile, outputPath);
            System.out.println("Decompressed file saved to: " + outputPath.toAbsolutePath());
        } else if (inputPath.endsWith(".jxl")) {
            String originalName = inputPath.replace(".jxl", "");
            Path outputPath = Paths.get(originalName);
            convertFromJXL(compressedFile, outputPath);
            System.out.println("Decompressed file saved to: " + outputPath.toAbsolutePath());
        } else {
            Path outputPath = Paths.get(inputPath);
            Files.copy(compressedFile, outputPath, StandardCopyOption.REPLACE_EXISTING);
            System.out.println("Copied file to: " + outputPath.toAbsolutePath());
        }
    }

    private static CompressionAlgorithm determineAlgorithm(String extension) {
        if (VIDEO_EXTENSIONS.contains(extension.toLowerCase())) {
            return CompressionAlgorithm.NONE;
        } else if (IMAGE_EXTENSIONS.contains(extension.toLowerCase())) {
            return CompressionAlgorithm.JXL;
        }
        return CompressionAlgorithm.LZ4;
    }

    private static void compressWithLZ4(Path input, Path output) throws IOException {
        byte[] inputData = Files.readAllBytes(input);
        LZ4Factory factory = LZ4Factory.fastestInstance();
        LZ4Compressor compressor = factory.fastCompressor();
        
        int maxLen = compressor.maxCompressedLength(inputData.length);
        byte[] compressed = new byte[maxLen];
        int compressedLen = compressor.compress(inputData, 0, inputData.length, compressed, 0, maxLen);
        
        try (FileOutputStream fos = new FileOutputStream(output.toFile());
             DataOutputStream dos = new DataOutputStream(fos)) {
            dos.writeInt(inputData.length);
            dos.writeInt(compressedLen);
            dos.write(compressed, 0, compressedLen);
        }
    }

    private static void decompressLZ4(Path input, Path output) throws IOException {
        try (FileInputStream fis = new FileInputStream(input.toFile());
             DataInputStream dis = new DataInputStream(fis)) {
            int originalLen = dis.readInt();
            int compressedLen = dis.readInt();
            byte[] compressed = new byte[compressedLen];
            dis.readFully(compressed);
            
            LZ4Factory factory = LZ4Factory.fastestInstance();
            LZ4FastDecompressor decompressor = factory.fastDecompressor();
            byte[] decompressed = new byte[originalLen];
            int decompressedLen = decompressor.decompress(compressed, 0, decompressed, 0, originalLen);
            
            Files.write(output, Arrays.copyOf(decompressed, decompressedLen));
        }
    }

    private static void convertToJXL(Path input, Path output) throws IOException, InterruptedException {
        try {
            ProcessBuilder pb = new ProcessBuilder(
                    "cjxl", "--lossless_jpeg=0", "-q", "95", input.toString(), output.toString()
            );
            pb.redirectErrorStream(true);
            Process process = pb.start();
            
            BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()));
            String line;
            while ((line = reader.readLine()) != null) {
                System.out.println(line);
            }
            
            int exitCode = process.waitFor();
            if (exitCode != 0) {
                throw new IOException("JPEG XL conversion failed with exit code: " + exitCode);
            }
        } catch (IOException e) {
            throw new IOException("cjxl (JPEG XL encoder) not found or not installed. Please install libjxl.", e);
        }
    }

    private static void convertFromJXL(Path input, Path output) throws IOException, InterruptedException {
        try {
            ProcessBuilder pb = new ProcessBuilder(
                    "djxl", input.toString(), output.toString()
            );
            pb.redirectErrorStream(true);
            Process process = pb.start();
            
            int exitCode = process.waitFor();
            if (exitCode != 0) {
                throw new IOException("JPEG XL decoding failed with exit code: " + exitCode);
            }
        } catch (IOException e) {
            throw new IOException("djxl (JPEG XL decoder) not found or not installed. Please install libjxl.", e);
        }
    }

    private static String getFileExtension(Path path) {
        String name = path.getFileName().toString();
        int lastDot = name.lastIndexOf('.');
        return lastDot > 0 ? name.substring(lastDot + 1) : "";
    }

    enum CompressionAlgorithm {
        LZ4,
        JXL,
        NONE
    }
}