package com.guangmu.duo.shell;

interface IRemoteFileService {
    String scanFiles(String root, int maxDepth, boolean includeHidden, String outPath);
    String sha256(String path);
    boolean exists(String path);
    boolean delete(String path);
    String rename(String path, String newName);
    boolean mkdirs(String path);
    boolean copyFile(String src, String dst, boolean move);
}
