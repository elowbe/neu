package com.jinteractive.math;
import org.jocl.*;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.nio.ByteBuffer;

public class OpenCLShader {
    static {
        OpenCLUtils.initialize();
    }

    public static BufferedImage processImageWithKernel(String kernelSource, BufferedImage image) {
        int width = image.getWidth();
        int height = image.getHeight();

        // Convert the BufferedImage to a byte array
        byte[] imageData = ((DataBufferByte) image.getRaster().getDataBuffer()).getData();

        // Create input image buffer
        cl_image_format imageFormat = new cl_image_format();  
        imageFormat.image_channel_order = CL.CL_RGB;
        imageFormat.image_channel_data_type = CL.CL_UNSIGNED_INT8;

        cl_mem inputImage = CL.clCreateImage2D(OpenCLUtils.getContext(), 
            CL.CL_MEM_READ_ONLY | CL.CL_MEM_COPY_HOST_PTR, 
            new cl_image_format[]{imageFormat}, 
            width, height, width * 3, Pointer.to(imageData), null);

        // Create output image buffer
        cl_mem outputImage = CL.clCreateImage2D(OpenCLUtils.getContext(), 
            CL.CL_MEM_WRITE_ONLY, 
            new cl_image_format[]{imageFormat}, 
            width, height, 0, null, null);

        // Create and build the program
        cl_program program = OpenCLUtils.createProgram(kernelSource);
        cl_kernel kernel = OpenCLUtils.createKernel(program, "processImage");

        // Create the sampler
        cl_sampler sampler = CL.clCreateSampler(OpenCLUtils.getContext(), 
            CL.CL_FALSE, CL.CL_ADDRESS_CLAMP_TO_EDGE, CL.CL_FILTER_NEAREST, null);

        // Set the kernel arguments
        CL.clSetKernelArg(kernel, 0, Sizeof.cl_mem, Pointer.to(inputImage));
        CL.clSetKernelArg(kernel, 1, Sizeof.cl_mem, Pointer.to(outputImage));
        CL.clSetKernelArg(kernel, 2, Sizeof.cl_sampler, Pointer.to(sampler));

        // Set the work-item dimensions
        long globalWorkSize[] = new long[]{width, height};

        // Execute the kernel
        OpenCLUtils.enqueueNDRangeKernel(kernel, globalWorkSize);
        OpenCLUtils.finish();

        // Read the output data
        ByteBuffer outputBuffer = ByteBuffer.allocate(imageData.length);
        long[] origin = new long[]{0, 0, 0};
        long[] region = new long[]{width, height, 1};
        CL.clEnqueueReadImage(OpenCLUtils.getCommandQueue(), outputImage, CL.CL_TRUE, 
            origin, region, 0, 0, Pointer.to(outputBuffer), 0, null, null);

        // Create the output BufferedImage
        BufferedImage outputBufferedImage = new BufferedImage(width, height, image.getType());
        byte[] outputData = ((DataBufferByte) outputBufferedImage.getRaster().getDataBuffer()).getData();
        outputBuffer.get(outputData);

        // Release OpenCL resources
        OpenCLUtils.releaseKernel(kernel);
        OpenCLUtils.releaseProgram(program);
        OpenCLUtils.releaseBuffer(inputImage);
        OpenCLUtils.releaseBuffer(outputImage);
        CL.clReleaseSampler(sampler);
        OpenCLUtils.cleanup();

        return outputBufferedImage;
    }
}
