package com.loom.graph.nodes;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.security.KeyFactory;
import java.security.NoSuchAlgorithmException;
import java.security.PrivateKey;
import java.security.spec.InvalidKeySpecException;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;

import javax.crypto.Cipher;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class RsaDecryptFileNode extends Node {
    {
        nodeDescription = "Reads a file of length-prefixed RSA encrypted blocks, decrypts it using a Base64 PKCS#8 private key, and writes a plaintext file; defaults to removing .encrypted or adding .decrypted.";
    }

    
    public RsaDecryptFileNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "encryptedFile", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "privateKey", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "outputFile", IOState.INPUT, false));
        addAttribute(new Attribute(this, String.class, "decryptedFile", IOState.OUTPUT, false));
    }
    
    @Override
    public void execute() {
        try {
            String encryptedFilePath = getAttributeValueAs("encryptedFile", String.class);
            String privateKeyBase64 = getAttributeValueAs("privateKey", String.class);
            String outputFilePath = getAttributeValueAs("outputFile", String.class);
            
            if (encryptedFilePath == null || privateKeyBase64 == null) {
                getAttribute("decryptedFile").setValue("Error: Encrypted file and private key are required");
                return;
            }
            
            // Clean up file paths
            encryptedFilePath = encryptedFilePath.replace("\"", "").replace("'", "").replace("\\", "/");
            if (outputFilePath != null) {
                outputFilePath = outputFilePath.replace("\"", "").replace("'", "").replace("\\", "/");
            } else {
                // Default output file name
                if (encryptedFilePath.endsWith(".encrypted")) {
                    outputFilePath = encryptedFilePath.substring(0, encryptedFilePath.length() - ".encrypted".length());
                } else {
                    outputFilePath = encryptedFilePath + ".decrypted";
                }
            }
            
            File encryptedFile = new File(encryptedFilePath);
            if (!encryptedFile.exists()) {
                getAttribute("decryptedFile").setValue("Error: Encrypted file does not exist");
                return;
            }
            
            // Decode private key from Base64
            byte[] privateKeyBytes = Base64.getDecoder().decode(privateKeyBase64);
            PKCS8EncodedKeySpec keySpec = new PKCS8EncodedKeySpec(privateKeyBytes);
            KeyFactory keyFactory = KeyFactory.getInstance("RSA");
            PrivateKey privateKey = keyFactory.generatePrivate(keySpec);
            
            // Decrypt the file data
            Cipher cipher = Cipher.getInstance("RSA");
            cipher.init(Cipher.DECRYPT_MODE, privateKey);
            
            FileInputStream fis = new FileInputStream(encryptedFile);
            FileOutputStream fos = new FileOutputStream(outputFilePath);
            
            try {
                // Read encrypted blocks and decrypt them
                while (fis.available() > 0) {
                    // Read block size (4 bytes)
                    int blockSize = readInt(fis);
                    if (blockSize <= 0 || blockSize > 1024) { // Sanity check
                        throw new IOException("Invalid block size: " + blockSize);
                    }
                    
                    // Read encrypted block
                    byte[] encryptedBlock = new byte[blockSize];
                    int bytesRead = fis.read(encryptedBlock);
                    if (bytesRead != blockSize) {
                        throw new IOException("Unexpected end of file");
                    }
                    
                    // Decrypt block
                    byte[] decryptedBlock = cipher.doFinal(encryptedBlock);
                    
                    // Write decrypted block
                    fos.write(decryptedBlock);
                }
            } finally {
                fis.close();
                fos.close();
            }
            
            getAttribute("decryptedFile").setValue(outputFilePath);
            
        } catch (NoSuchAlgorithmException | InvalidKeySpecException e) {
            getAttribute("decryptedFile").setValue("Error: Invalid key format - " + e.getMessage());
        } catch (javax.crypto.BadPaddingException e) {
            getAttribute("decryptedFile").setValue("Error: Decryption failed - wrong key or corrupted data");
        } catch (IOException e) {
            getAttribute("decryptedFile").setValue("Error: File I/O error - " + e.getMessage());
        } catch (Exception e) {
            getAttribute("decryptedFile").setValue("Error: " + e.getMessage());
        }
    }
    
    private int readInt(FileInputStream fis) throws IOException {
        int ch1 = fis.read();
        int ch2 = fis.read();
        int ch3 = fis.read();
        int ch4 = fis.read();
        if ((ch1 | ch2 | ch3 | ch4) < 0) {
            throw new IOException("Unexpected end of file");
        }
        return ((ch1 << 24) + (ch2 << 16) + (ch3 << 8) + ch4);
    }
}


