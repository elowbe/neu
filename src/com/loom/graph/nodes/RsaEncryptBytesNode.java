package com.loom.graph.nodes;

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

public class RsaEncryptBytesNode extends Node {
    {
        nodeDescription = "Encrypts arbitrary bytes in RSA-sized blocks using a Base64 X.509 public key and outputs a custom byte stream with length-prefixed ciphertext blocks for RsaDecryptBytesNode.";
    }

    
    public RsaEncryptBytesNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, byte[].class, "input", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "publicKey", IOState.INPUT, true));
        addAttribute(new Attribute(this, byte[].class, "encrypted", IOState.OUTPUT, false));
    }
    
    @Override
    public void execute() {
        try {
            Object inputObj = getAttribute("input").getValue();
            byte[] inputBytes = null;
            if (inputObj instanceof byte[]) {
                inputBytes = (byte[]) inputObj;
            } else if (inputObj != null) {
                // Try to convert to byte array
                inputBytes = inputObj.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
            }
            
            String publicKeyBase64 = getAttributeValueAs("publicKey", String.class);
            
            if (inputBytes == null || publicKeyBase64 == null) {
                getAttribute("encrypted").setValue(new byte[0]);
                return;
            }
            
            // Decode public key from Base64
            byte[] publicKeyBytes = Base64.getDecoder().decode(publicKeyBase64);
            X509EncodedKeySpec keySpec = new X509EncodedKeySpec(publicKeyBytes);
            KeyFactory keyFactory = KeyFactory.getInstance("RSA");
            PublicKey publicKey = keyFactory.generatePublic(keySpec);
            
            // Encrypt the byte array
            Cipher cipher = Cipher.getInstance("RSA");
            cipher.init(Cipher.ENCRYPT_MODE, publicKey);
            
            // RSA has size limitations, so we need to handle large byte arrays
            int maxBlockSize = getMaxEncryptBlockSize(publicKey);
            
            // Calculate number of blocks needed
            int numBlocks = (inputBytes.length + maxBlockSize - 1) / maxBlockSize;
            int encryptedSize = numBlocks * (publicKey.getEncoded().length);
            
            // We'll store blocks with size prefix: [block1_size][block1_data][block2_size][block2_data]...
            java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
            
            int offset = 0;
            while (offset < inputBytes.length) {
                int blockSize = Math.min(maxBlockSize, inputBytes.length - offset);
                byte[] block = new byte[blockSize];
                System.arraycopy(inputBytes, offset, block, 0, blockSize);
                
                byte[] encryptedBlock = cipher.doFinal(block);
                
                // Write block size (4 bytes) followed by encrypted block
                writeInt(baos, encryptedBlock.length);
                baos.write(encryptedBlock);
                
                offset += blockSize;
            }
            
            byte[] encrypted = baos.toByteArray();
            getAttribute("encrypted").setValue(encrypted);
            
        } catch (NoSuchAlgorithmException | InvalidKeySpecException e) {
            getAttribute("encrypted").setValue(new byte[0]);
        } catch (Exception e) {
            getAttribute("encrypted").setValue(new byte[0]);
        }
    }
    
    private int getMaxEncryptBlockSize(PublicKey publicKey) {
        // RSA can encrypt blocks up to (keySize/8 - 11) bytes
        int keySize = publicKey.getEncoded().length;
        return (keySize - 11);
    }
    
    private void writeInt(java.io.ByteArrayOutputStream baos, int value) throws java.io.IOException {
        baos.write((value >>> 24) & 0xFF);
        baos.write((value >>> 16) & 0xFF);
        baos.write((value >>> 8) & 0xFF);
        baos.write(value & 0xFF);
    }
}

