package com.tumuyan.ncnn.realsr;

import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.util.Log;

import java.io.File;

public class UriUntils {

    private static final String TAG = "UriUntils";
    private static final String DEFAULT_FILE_NAME = "image";

    public static String getFileName(final Uri uri, Context context) {
        if (uri == null) {
            return DEFAULT_FILE_NAME;
        }

        // If the Uri resolves to a real filesystem path, use its file name.
        final String path = getPathFromUri(uri, context);
        if (path != null && path.length() > 0) {
            final String name = new File(path).getName();
            if (name != null && name.length() > 0) {
                Log.d(TAG, "uri-" + uri + "\npath-" + path);
                return name;
            }
        }

        // Otherwise query the content provider for a display name. The Cursor must
        // always be closed, and the result is validated before being used.
        String fileName = null;
        Cursor cursor = null;
        try {
            cursor = context.getContentResolver().query(uri, null, null, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                final int nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (nameIndex >= 0) {
                    fileName = cursor.getString(nameIndex);
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Failed to query display name for uri: " + uri, e);
        } finally {
            if (cursor != null) {
                cursor.close();
            }
        }

        if (fileName == null || fileName.length() == 0) {
            fileName = uri.getLastPathSegment();
        }
        return cleanFileName(fileName);
    }

    /** Strips any path separators from a fallback name and guarantees a non-empty result. */
    private static String cleanFileName(String name) {
        if (name == null) {
            return DEFAULT_FILE_NAME;
        }
        final int separator = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (separator >= 0) {
            name = name.substring(separator + 1);
        }
        return name.length() == 0 ? DEFAULT_FILE_NAME : name;
    }

    //------------------------强无敌并不是真的强无敌--增加了raw---------------------

    public static String getPathFromUri(final Uri uri, Context context) {
        if (uri == null) {
            return null;
        }

        if (DocumentsContract.isDocumentUri(context, uri)) {
            Log.w(TAG, "documentUri " + uri);
            // 如果是Android 4.4之後的版本，而且屬於文件URI
            try {
                final String authority = uri.getAuthority();
                // 判斷Authority是否為本地端檔案所使用的
                if ("com.android.externalstorage.documents".equals(authority)) {
                    // 外部儲存空間
                    final String docId = DocumentsContract.getDocumentId(uri);
                    final String[] divide = docId.split(":", 2);
                    if (divide.length < 2) {
                        return null;
                    }
                    if ("primary".equals(divide[0])) {
                        return Environment.getExternalStorageDirectory().getAbsolutePath()
                                .concat("/").concat(divide[1]);
                    }
                    // 非 primary 磁區（例如以 UUID 識別的 SD 卡）无法解析为真实路径
                    return null;
                } else if ("com.android.providers.downloads.documents".equals(authority)) {
                    // 下載目錄
                    final String docId = DocumentsContract.getDocumentId(uri);
                    if (docId.startsWith("raw:")) {
                        return docId.substring(4);
                    }
                    try {
                        final long id = Long.parseLong(docId.replaceFirst("^(msf):", ""));
                        final Uri downloadUri = ContentUris.withAppendedId(
                                Uri.parse("content://downloads/public_downloads"), id);
                        return queryAbsolutePath(context, downloadUri);
                    } catch (NumberFormatException e) {
                        return null;
                    }
                } else if ("com.android.providers.media.documents".equals(authority)) {
                    // 圖片、影音檔案
                    final String docId = DocumentsContract.getDocumentId(uri);
                    final String[] divide = docId.split(":", 2);
                    if (divide.length < 2) {
                        return null;
                    }
                    final String type = divide[0];
                    final Uri mediaUri;
                    if ("image".equals(type)) {
                        mediaUri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
                    } else if ("video".equals(type)) {
                        mediaUri = MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
                    } else if ("audio".equals(type)) {
                        mediaUri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
                    } else {
                        return null;
                    }
                    try {
                        return queryAbsolutePath(context,
                                ContentUris.withAppendedId(mediaUri, Long.parseLong(divide[1])));
                    } catch (NumberFormatException e) {
                        return null;
                    }
                }
            } catch (Exception e) {
                Log.w(TAG, "Failed to resolve document uri: " + uri, e);
                return null;
            }
        } else {

            final String scheme = uri.getScheme();
            final String Authority = uri.getAuthority();
            final String uripath = uri.getPath();

            // 如果是一般的URI
            String path = null;
            if ("content".equals(scheme)) {
                // 內容URI
                path = queryAbsolutePath(context, uri);
                if (path != null) {
                    //        } else if (!path.matches("^/storage/")) {
                } else {//通配content://********.provider/  不一定有效
                    if (Authority != null && uripath != null) {
                        if (Authority.length() > 1 && uripath.length() > 1) {
                            Log.w("fileProvider", "last.");
                            return getFPUriToPath(uri, context);
                        }
                    }
                }
            } else if ("file".equals(scheme)) {
                // 檔案URI
                path = uri.getPath();
            }
            return path;
        }
        return null;
    }


    public static String queryAbsolutePath(final Context context, final Uri uri) {
        final String[] projection = {MediaStore.MediaColumns.DATA};
        try (Cursor cursor = context.getContentResolver().query(uri, projection, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                final int index = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATA);
                return cursor.getString(index);
            }
        } catch (final Exception ex) {
            Log.w(TAG, "Failed to query absolute path for uri: " + uri, ex);
        }
        return null;
    }


//---------------从fileProvider获取------

    public static String getFPUriToPath(Uri uri, Context context) {
        // Intentionally a no-op. Reflecting into androidx.core.content.FileProvider's
        // private internals (getPathStrategy/PathStrategy) is brittle and no longer works
        // in Core 1.13, where the two-argument getPathStrategy was removed. Public
        // ContentResolver APIs / open content streams should be used instead; returning
        // null lets callers fall back gracefully.
        return null;
    }

}
