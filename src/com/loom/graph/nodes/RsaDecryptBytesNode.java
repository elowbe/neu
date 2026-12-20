package com.loom.graph.nodes;

import java.io.ByteArrayInputStream;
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

public class RsaDecryptBytesNode extends Node {
    {
        nodeDescription = "Decrypts the length-prefixed RSA block byte format produced by RsaEncryptBytesNode using a Base64 PKCS#8 private key and returns the concatenated plaintext bytes.";
    }

    
    public RsaDecryptBytesNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, byte[].class, "encrypted", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "privateKey", IOState.INPUT, true));
        addAttribute(new Attribute(this, byte[].class, "decrypted", IOState.OUTPUT, false));
    }
    
    @Override
    public void execute() {
        try {
            Object encryptedObj = getAttribute("encrypted").getValue();
            byte[] encryptedBytes = null;
            if (encryptedObj instanceof byte[]) {
                encryptedBytes = (byte[]) encryptedObj;
            } else if (encryptedObj != null) {
                // Try to convert to byte array
                encryptedBytes = encryptedObj.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
            }
            
            String privateKeyBase64 = getAttributeValueAs("privateKey", String.class);
            
            if (encryptedBytes == null || privateKeyBase64 == null) {
                getAttribute("decrypted").setValue(new byte[0]);
                return;
            }
            
            // Decode private key from Base64
            byte[] privateKeyBytes = Base64.getDecoder().decode(privateKeyBase64);
            PKCS8EncodedKeySpec keySpec = new PKCS8EncodedKeySpec(privateKeyBytes);
            KeyFactory keyFactory = KeyFactory.getInstance("RSA");
            PrivateKey privateKey = keyFactory.generatePrivate(keySpec);
            
            // Decrypt the byte array
            Cipher cipher = Cipher.getInstance("RSA");
            cipher.init(Cipher.DECRYPT_MODE, privateKey);
            
            ByteArrayInputStream bais = new ByteArrayInputStream(encryptedBytes);
            java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
            
            // Read encrypted blocks and decrypt them
            while (bais.available() > 0) {
                // Read block size (4 bytes)
                int blockSize = readInt(bais);
                if (blockSize <= 0 || blockSize > 1024) { // Sanity check
                    throw new Exception("Invalid block size: " + blockSize);
                }
                
                // Read encrypted block
                byte[] encryptedBlock = new byte[blockSize];
                int bytesRead = bais.read(encryptedBlock);
                if (bytesRead != blockSize) {
                    throw new Exception("Unexpected end of data");
                }
                
                // Decrypt block
                byte[] decryptedBlock = cipher.doFinal(encryptedBlock);
                
                // Write decrypted block
                baos.write(decryptedBlock);
            }
            
            byte[] decrypted = baos.toByteArray();
            getAttribute("decrypted").setValue(decrypted);
            
        } catch (NoSuchAlgorithmException | InvalidKeySpecException e) {
            getAttribute("decrypted").setValue(new byte[0]);
        } catch (javax.crypto.BadPaddingException e) {
            getAttribute("decrypted").setValue(new byte[0]);
        } catch (Exception e) {
            getAttribute("decrypted").setValue(new byte[0]);
        }
    }
    
    private int readInt(ByteArrayInputStream bais) throws Exception {
        int ch1 = bais.read();
        int ch2 = bais.read();
        int ch3 = bais.read();
        int ch4 = bais.read();
        if ((ch1 | ch2 | ch3 | ch4) < 0) {
            throw new Exception("Unexpected end of data");
        }
        return ((ch1 << 24) + (ch2 << 16) + (ch3 << 8) + ch4);
    }
}

