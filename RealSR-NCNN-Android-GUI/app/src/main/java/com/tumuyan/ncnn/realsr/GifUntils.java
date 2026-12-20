package com.tumuyan.ncnn.realsr;


import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;

/**
 * GIF89a 辅助解析工具类。
 *
 * 注意：当前工程中 GIF 的实际处理由 ImageMagick 完成，此类目前没有调用方，
 * 保留以备后用。此处按照 GIF89a 规范修正了扩展块、局部颜色表以及尺寸字段的解析。
 */
public class GifUntils {

    public static int getGifFrameCount(String filePath) {
        try (FileInputStream fis = new FileInputStream(new File(filePath));
             BufferedInputStream bis = new BufferedInputStream(fis)) {
            // 检查GIF文件头
            byte[] header = new byte[6];
            if (bis.read(header) != header.length || !isGifHeader(header)) {
                return -1;
            }

            // 读取GIF文件的逻辑屏幕描述符
            byte[] lsd = new byte[7];
            if (bis.read(lsd) != lsd.length) {
                return -1;
            }

            // 逻辑屏幕描述符的宽度/高度为小端 16 位值
            int width = getLowByte(lsd[0]) | getHighByte(lsd[1]);
            int height = getLowByte(lsd[2]) | getHighByte(lsd[3]);
            // LSD 布局：0-1 宽、2-3 高、4 打包标志、5 背景色、6 像素宽高比
            int flags = lsd[4] & 0xFF;
            boolean hasGlobalColorTable = (flags & 0x80) != 0;
            int globalColorTableSize = hasGlobalColorTable ? (1 << ((flags & 0x07) + 1)) : 0;

            // 跳过全局颜色表
            if (!skipFully(bis, (long) globalColorTableSize * 3)) {
                return -1;
            }

            int frameCount = 0;
            while (true) {
                int block = bis.read();
                if (block == 0x2C) { // 图像数据块
                    frameCount++;
                    // 解析图像数据块
                    byte[] imageDescriptor = new byte[9];
                    if (bis.read(imageDescriptor) != imageDescriptor.length) {
                        return frameCount;
                    }
                    // 仅当局部颜色表标志位(0x80)置位时才存在局部颜色表，
                    // 每项 3 字节，共 1 << ((flags & 0x07) + 1) 项。
                    int packed = imageDescriptor[3] & 0xFF;
                    if ((packed & 0x80) != 0) {
                        int localColorTableSize = 1 << ((packed & 0x07) + 1);
                        if (!skipFully(bis, (long) localColorTableSize * 3)) {
                            return frameCount;
                        }
                    }
                    skipSubBlocks(bis);
                } else if (block == 0x21) { // 扩展块
                    int extensionLabel = bis.read();
                    if (extensionLabel == 0xF9) { // 图形控制扩展块
                        skipGraphicControlExtension(bis);
                    } else {
                        skipSubBlocks(bis);
                    }
                } else if (block == 0x3B) { // 文件尾
                    return frameCount;
                } else {
                    return -1; // 未知块类型或 EOF
                }
            }
        } catch (IOException e) {
            e.printStackTrace();
            return -1;
        }
    }

    public static boolean isGifAnimation(String filePath) {
        try (FileInputStream fis = new FileInputStream(new File(filePath));
             BufferedInputStream bis = new BufferedInputStream(fis)) {
            // 检查GIF文件头
            byte[] header = new byte[6];
            if (bis.read(header) != header.length || !isGifHeader(header)) {
                return false;
            }

            // 读取GIF文件的逻辑屏幕描述符
            byte[] lsd = new byte[7];
            if (bis.read(lsd) != lsd.length) {
                return false;
            }

            // 逻辑屏幕描述符的宽度/高度为小端 16 位值
            int width = getLowByte(lsd[0]) | getHighByte(lsd[1]);
            int height = getLowByte(lsd[2]) | getHighByte(lsd[3]);
            // LSD 布局：0-1 宽、2-3 高、4 打包标志、5 背景色、6 像素宽高比
            int flags = lsd[4] & 0xFF;
            boolean hasGlobalColorTable = (flags & 0x80) != 0;
            int globalColorTableSize = hasGlobalColorTable ? (1 << ((flags & 0x07) + 1)) : 0;

            // 跳过全局颜色表
            if (!skipFully(bis, (long) globalColorTableSize * 3)) {
                return false;
            }

            int frameCount = 0;
            while (true) {
                int block = bis.read();
                if (block == 0x2C) { // 图像数据块
                    frameCount++;
                    if (frameCount > 1) {
                        return true;
                    }
                    // 解析图像数据块
                    byte[] imageDescriptor = new byte[9];
                    if (bis.read(imageDescriptor) != imageDescriptor.length) {
                        return frameCount > 1;
                    }
                    // 仅当局部颜色表标志位(0x80)置位时才存在局部颜色表
                    int packed = imageDescriptor[3] & 0xFF;
                    if ((packed & 0x80) != 0) {
                        int localColorTableSize = 1 << ((packed & 0x07) + 1);
                        if (!skipFully(bis, (long) localColorTableSize * 3)) {
                            return frameCount > 1;
                        }
                    }
                    skipSubBlocks(bis);
                } else if (block == 0x21) { // 扩展块
                    int extensionLabel = bis.read();
                    if (extensionLabel == 0xF9) { // 图形控制扩展块
                        skipGraphicControlExtension(bis);
                    } else {
                        skipSubBlocks(bis);
                    }
                } else if (block == 0x3B) { // 文件尾
                    return frameCount > 1;
                } else {
                    return false; // 未知块类型或 EOF
                }
            }
        } catch (IOException e) {
            e.printStackTrace();
            return false;
        }
    }

    private static boolean isGifHeader(byte[] header) {
        return header[0] == 'G' && header[1] == 'I' && header[2] == 'F';
    }

    private static int getLowByte(byte b) {
        return b & 0xFF;
    }

    private static int getHighByte(byte b) {
        return (b & 0xFF) << 8;
    }

    /**
     * 跳过一个图形控制扩展块(GCE)：
     * 0xF9 [块大小=0x04] [4 字节数据] [0x00 终止符]。
     */
    private static void skipGraphicControlExtension(BufferedInputStream bis) throws IOException {
        int blockSize = bis.read();
        if (blockSize < 0) { // EOF
            return;
        }
        if (blockSize > 0) {
            if (!skipFully(bis, blockSize)) {
                return;
            }
        }
        bis.read(); // 块终止符 0x00
    }

    private static void skipSubBlocks(BufferedInputStream bis) throws IOException {
        int blockSize;
        while ((blockSize = bis.read()) > 0) {
            // skip() 可能只跳过部分字节，必须检查返回值；EOF 时停止而不是死循环。
            if (!skipFully(bis, blockSize)) {
                return;
            }
        }
        // blockSize == 0 (终止符) 或 -1 (EOF)：结束
    }

    /** 尽可能精确跳过 count 字节；遇到 EOF 返回 false。 */
    private static boolean skipFully(BufferedInputStream bis, long count) throws IOException {
        long remaining = count;
        while (remaining > 0) {
            long skipped = bis.skip(remaining);
            if (skipped > 0) {
                remaining -= skipped;
            } else {
                // skip() 返回 0 时读一个字节以确保前进，同时用于检测 EOF。
                if (bis.read() == -1) {
                    return false;
                }
                remaining--;
            }
        }
        return true;
    }
}
