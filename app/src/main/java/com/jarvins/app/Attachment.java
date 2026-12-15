package com.jarvins.app;

import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.pdf.PdfRenderer;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Arquivo que o usuário quer que a IA analise: imagem, PDF (vira imagens das páginas) ou documento de texto. */
final class Attachment {
    String name = "arquivo";
    String kind = "arquivo";
    String text;
    final List<String> images = new ArrayList<>();

    static Attachment load(Context c, Uri uri) throws Exception {
        Attachment a = new Attachment();
        String mime = c.getContentResolver().getType(uri);
        if (mime == null) mime = "";
        Cursor cur = null;
        try {
            cur = c.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (cur != null && cur.moveToFirst() && cur.getString(0) != null) a.name = cur.getString(0);
        } catch (Exception ignored) {
        } finally {
            if (cur != null) cur.close();
        }
        String lower = a.name.toLowerCase();

        if (mime.startsWith("image/")) {
            a.kind = "imagem";
            Bitmap b = decode(c, uri);
            a.images.add(toDataUrl(b, 85));
        } else if (mime.equals("application/pdf") || lower.endsWith(".pdf")) {
            a.kind = "PDF";
            ParcelFileDescriptor pfd = c.getContentResolver().openFileDescriptor(uri, "r");
            if (pfd == null) throw new Exception("sem acesso ao PDF");
            PdfRenderer r = new PdfRenderer(pfd);
            try {
                int pages = Math.min(r.getPageCount(), 6);
                for (int i = 0; i < pages; i++) {
                    PdfRenderer.Page p = r.openPage(i);
                    int w = 1100;
                    int h = Math.max(1, (int) ((long) w * p.getHeight() / Math.max(1, p.getWidth())));
                    Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                    new Canvas(bmp).drawColor(Color.WHITE);
                    p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                    p.close();
                    a.images.add(toDataUrl(bmp, 80));
                    bmp.recycle();
                }
                if (r.getPageCount() > pages) {
                    a.text = "(O PDF tem " + r.getPageCount() + " páginas; foram enviadas só as " + pages + " primeiras.)";
                }
            } finally {
                r.close();
                pfd.close();
            }
        } else if (lower.endsWith(".docx")) {
            a.kind = "documento";
            InputStream in = c.getContentResolver().openInputStream(uri);
            ZipInputStream z = new ZipInputStream(in);
            ZipEntry e;
            String xml = null;
            while ((e = z.getNextEntry()) != null) {
                if (e.getName().equals("word/document.xml")) {
                    xml = new String(Net.readAll(z), "UTF-8");
                    break;
                }
            }
            z.close();
            if (xml == null) throw new Exception("docx sem texto");
            xml = xml.replace("</w:p>", "\n").replaceAll("<[^>]+>", "");
            a.text = limit(xml);
        } else if (mime.startsWith("text/") || mime.contains("json") || mime.contains("xml") || mime.contains("csv")
                || lower.matches(".*\\.(txt|md|csv|json|log|html|htm|xml|tsv)$")) {
            a.kind = "documento";
            InputStream in = c.getContentResolver().openInputStream(uri);
            a.text = limit(new String(Net.readAll(in), "UTF-8"));
        } else {
            throw new Exception("tipo não suportado: " + mime);
        }
        return a;
    }

    private static String limit(String s) {
        s = s.trim();
        return s.length() > 60000 ? s.substring(0, 60000) : s;
    }

    private static Bitmap decode(Context c, Uri uri) throws Exception {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        InputStream in = c.getContentResolver().openInputStream(uri);
        BitmapFactory.decodeStream(in, null, o);
        in.close();
        int sample = 1;
        while (o.outWidth / sample > 2400 || o.outHeight / sample > 2400) sample *= 2;
        o = new BitmapFactory.Options();
        o.inSampleSize = sample;
        in = c.getContentResolver().openInputStream(uri);
        Bitmap b = BitmapFactory.decodeStream(in, null, o);
        in.close();
        if (b == null) throw new Exception("imagem inválida");
        int rot = 0;
        try {
            InputStream ei = c.getContentResolver().openInputStream(uri);
            int ori = new ExifInterface(ei).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1);
            ei.close();
            if (ori == 6) rot = 90;
            else if (ori == 3) rot = 180;
            else if (ori == 8) rot = 270;
        } catch (Exception ignored) { }
        if (rot != 0) {
            Matrix m = new Matrix();
            m.postRotate(rot);
            b = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
        }
        int max = Math.max(b.getWidth(), b.getHeight());
        if (max > 1600) {
            float f = 1600f / max;
            b = Bitmap.createScaledBitmap(b, Math.round(b.getWidth() * f), Math.round(b.getHeight() * f), true);
        }
        return b;
    }

    private static String toDataUrl(Bitmap b, int q) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.JPEG, q, o);
        return "data:image/jpeg;base64," + Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP);
    }
}
