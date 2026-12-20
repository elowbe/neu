package com.loom.graph.nodes;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.security.KeyFactory;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.security.spec.InvalidKeySpecException;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

import javax.crypto.Cipher;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class RsaEncryptFileNode extends Node {
    {
        nodeDescription = "Reads a local file, encrypts its bytes in length-prefixed RSA blocks using a Base64 X.509 public key, and writes an encrypted file, defaulting to the original path plus .encrypted.";
    }

    
    public RsaEncryptFileNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "inputFile", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "publicKey", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "outputFile", IOState.INPUT, false));
        addAttribute(new Attribute(this, String.class, "encryptedFile", IOState.OUTPUT, false));
    }
    
    @Override
    public void execute() {
        try {
            String inputFilePath = getAttributeValueAs("inputFile", String.class);
            String publicKeyBase64 = getAttributeValueAs("publicKey", String.class);
            String outputFilePath = getAttributeValueAs("outputFile", String.class);
            
            if (inputFilePath == null || publicKeyBase64 == null) {
                getAttribute("encryptedFile").setValue("Error: Input file and public key are required");
                return;
            }
            
            // Clean up file paths
            inputFilePath = inputFilePath.replace("\"", "").replace("'", "").replace("\\", "/");
            if (outputFilePath != null) {
                outputFilePath = outputFilePath.replace("\"", "").replace("'", "").replace("\\", "/");
            } else {
                // Default output file name
                outputFilePath = inputFilePath + ".encrypted";
            }
            
            File inputFile = new File(inputFilePath);
            if (!inputFile.exists()) {
                getAttribute("encryptedFile").setValue("Error: Input file does not exist");
                return;
            }
            
            // Decode public key from Base64
            byte[] publicKeyBytes = Base64.getDecoder().decode(publicKeyBase64);
            X509EncodedKeySpec keySpec = new X509EncodedKeySpec(publicKeyBytes);
            KeyFactory keyFactory = KeyFactory.getInstance("RSA");
            PublicKey publicKey = keyFactory.generatePublic(keySpec);
            
            // Read input file
            byte[] fileBytes = Files.readAllBytes(inputFile.toPath());
            
            // Encrypt the file data
            Cipher cipher = Cipher.getInstance("RSA");
            cipher.init(Cipher.ENCRYPT_MODE, publicKey);
            
            // RSA has size limitations, so we need to handle large files
            // For files larger than the RSA block size, we'll encrypt in chunks
            int maxBlockSize = getMaxEncryptBlockSize(publicKey);
            FileOutputStream fos = new FileOutputStream(outputFilePath);
            
            try {
                int offset = 0;
                while (offset < fileBytes.length) {
                    int blockSize = Math.min(maxBlockSize, fileBytes.length - offset);
                    byte[] block = new byte[blockSize];
                    System.arraycopy(fileBytes, offset, block, 0, blockSize);
                    
                    byte[] encryptedBlock = cipher.doFinal(block);
                    
                    // Write block size (4 bytes) followed by encrypted block
                    writeInt(fos, encryptedBlock.length);
                    fos.write(encryptedBlock);
                    
                    offset += blockSize;
                }
            } finally {
                fos.close();
            }
            
            getAttribute("encryptedFile").setValue(outputFilePath);
            
        } catch (NoSuchAlgorithmException | InvalidKeySpecException e) {
            getAttribute("encryptedFile").setValue("Error: Invalid key format - " + e.getMessage());
        } catch (IOException e) {
            getAttribute("encryptedFile").setValue("Error: File I/O error - " + e.getMessage());
        } catch (Exception e) {
            getAttribute("encryptedFile").setValue("Error: " + e.getMessage());
        }
    }
    
    private int getMaxEncryptBlockSize(PublicKey publicKey) {
        // RSA can encrypt blocks up to (keySize/8 - 11) bytes
        // For 2048-bit key: 256 - 11 = 245 bytes
        // For 4096-bit key: 512 - 11 = 501 bytes
        int keySize = publicKey.getEncoded().length;
        return (keySize - 11);
    }
    
    private void writeInt(FileOutputStream fos, int value) throws IOException {
        fos.write((value >>> 24) & 0xFF);
        fos.write((value >>> 16) & 0xFF);
        fos.write((value >>> 8) & 0xFF);
        fos.write(value & 0xFF);
    }
}


