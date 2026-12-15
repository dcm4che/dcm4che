/*
 * **** BEGIN LICENSE BLOCK *****
 * Version: MPL 1.1/GPL 2.0/LGPL 2.1
 *
 * The contents of this file are subject to the Mozilla Public License Version
 * 1.1 (the "License"); you may not use this file except in compliance with
 * the License. You may obtain a copy of the License at
 * http://www.mozilla.org/MPL/
 *
 * Software distributed under the License is distributed on an "AS IS" basis,
 * WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License
 * for the specific language governing rights and limitations under the
 * License.
 *
 * The Original Code is part of dcm4che, an implementation of DICOM(TM) in
 * Java(TM), hosted at https://github.com/dcm4che.
 *
 * The Initial Developer of the Original Code is
 * J4Care.
 * Portions created by the Initial Developer are Copyright (C) 2026
 * the Initial Developer. All Rights Reserved.
 *
 * Contributor(s):
 * See @authors listed below
 *
 * Alternatively, the contents of this file may be used under the terms of
 * either the GNU General Public License Version 2 or later (the "GPL"), or
 * the GNU Lesser General Public License Version 2.1 or later (the "LGPL"),
 * in which case the provisions of the GPL or the LGPL are applicable instead
 * of those above. If you wish to allow use of your version of this file only
 * under the terms of either the GPL or the LGPL, and not to allow others to
 * use your version of this file under the terms of the MPL, indicate your
 * decision by deleting the provisions above and replace them with the notice
 * and other provisions required by the GPL or the LGPL. If you do not delete
 * the provisions above, a recipient may use your version of this file under
 * the terms of any one of the MPL, the GPL or the LGPL.
 *
 * **** END LICENSE BLOCK *****
 *
 */

package org.dcm4che3.imageio.dcm;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.awt.image.DataBufferUShort;
import java.awt.image.Raster;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;

import javax.imageio.ImageIO;

import org.dcm4che3.data.Attributes;
import org.dcm4che3.data.BulkData;
import org.dcm4che3.data.Fragments;
import org.dcm4che3.data.Tag;
import org.dcm4che3.imageio.plugins.dcm.DicomImageReader;
import org.dcm4che3.imageio.plugins.dcm.DicomMetaData;
import org.dcm4che3.io.DicomInputStream;
import org.dcm4che3.io.DicomInputStream.IncludeBulkData;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * The native decoder opens a compressed file by its path. On Windows its file functions refuse a path of 260
 * characters or more as written, also when the path is long only by redundant ".." segments.
 * <p>
 * The file route is taken when the reader gets the attributes with the pixel data as bulk data URIs; with an
 * {@code ImageInputStream} the frame is read into memory and no path is involved.
 *
 * @author Nicolas Roduit
 */
public class LongPathImageReaderTest {

    private static final String TEST_DATA_DIR = "target/test-data/";

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    @Test
    public void readCompressedFileWithAPathLongerThanTheWindowsLimit() throws IOException {
        for (String name : new String[] { "CT-JPEGLosslessSV1.dcm", "MR-JPEGLosslessSV1.dcm" }) {
            File source = new File(TEST_DATA_DIR + name);
            short[] expected = read(metadataOf(source));

            File dir = tempFolder.newFolder();
            while (dir.getAbsolutePath().length() < 300) {
                dir = new File(dir, "directory-name-of-thirty-chars");
            }
            assertTrue(dir.mkdirs());
            File longFile = new File(dir, name);
            Files.copy(source.toPath(), longFile.toPath());
            File redundant = new File(dir, ".." + File.separator + dir.getName() + File.separator + name);

            assertTrue(longFile.getAbsolutePath().length() >= 300);
            assertArrayEquals(name, expected, read(metadataOf(longFile)));
            assertArrayEquals(name, expected, read(metadataOf(redundant)));
        }
    }

    @Test
    public void failWhenTheCompressedPixelDataCannotBeDecoded() throws IOException {
        File file = tempFolder.newFile("CT-JPEGLosslessSV1.dcm");
        Files.copy(new File(TEST_DATA_DIR + "CT-JPEGLosslessSV1.dcm").toPath(), file.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        DicomMetaData metadata = metadataOf(file);
        // The fragments keep their place but hold no codestream: the native decoder returns an empty image,
        // which must be an error and not an image
        Fragments fragments = (Fragments) metadata.getAttributes().getValue(Tag.PixelData);
        try (RandomAccessFile raf = new RandomAccessFile(file, "rw")) {
            for (Object fragment : fragments) {
                if (fragment instanceof BulkData) {
                    BulkData bulk = (BulkData) fragment;
                    raf.seek(bulk.offset());
                    raf.write(new byte[bulk.length()]);
                }
            }
        }
        assertThrows(IOException.class, () -> read(metadata));
    }

    private static DicomMetaData metadataOf(File file) throws IOException {
        try (DicomInputStream dis = new DicomInputStream(file)) {
            dis.setIncludeBulkData(IncludeBulkData.URI);
            Attributes attrs = dis.readDataset();
            return new DicomMetaData(dis.getFileMetaInformation(), attrs);
        }
    }

    private static short[] read(DicomMetaData metadata) throws IOException {
        DicomImageReader reader = (DicomImageReader) ImageIO.getImageReadersByFormatName("DICOM").next();
        try {
            reader.setInput(metadata);
            Raster raster = reader.readRaster(0, reader.getDefaultReadParam());
            assertEquals(reader.getWidth(0), raster.getWidth());
            return ((DataBufferUShort) raster.getDataBuffer()).getData().clone();
        } finally {
            reader.dispose();
        }
    }
}
