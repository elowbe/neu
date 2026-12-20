package com.jinteractive.math;
import org.jocl.*;

public class OpenCLUtils {
    private static cl_platform_id platform;
    private static cl_device_id device;
    private static cl_context context;
    private static cl_command_queue commandQueue;

    static {
        initialize();
    }

    public static void initialize() {
        // Enable exceptions and subsequently omit error checks in this sample
        CL.setExceptionsEnabled(true);

        // Obtain the number of platforms
        int[] numPlatformsArray = new int[1];
        CL.clGetPlatformIDs(0, null, numPlatformsArray);
        int numPlatforms = numPlatformsArray[0];

        // Obtain the platform IDs
        cl_platform_id[] platforms = new cl_platform_id[numPlatforms];
        CL.clGetPlatformIDs(platforms.length, platforms, null);
        platform = platforms[0];

        // Obtain the number of devices for the platform
        int[] numDevicesArray = new int[1];
        CL.clGetDeviceIDs(platform, CL.CL_DEVICE_TYPE_ALL, 0, null, numDevicesArray);
        int numDevices = numDevicesArray[0];

        // Obtain the device IDs
        cl_device_id[] devices = new cl_device_id[numDevices];
        CL.clGetDeviceIDs(platform, CL.CL_DEVICE_TYPE_ALL, devices.length, devices, null);
        device = devices[0];

        // Create a context for the selected device
        cl_context_properties contextProperties = new cl_context_properties();
        contextProperties.addProperty(CL.CL_CONTEXT_PLATFORM, platform);
        context = CL.clCreateContext(contextProperties, 1, new cl_device_id[]{device}, null, null, null);

        // Create a command-queue
        commandQueue = CL.clCreateCommandQueueWithProperties(context, device, null, null);
    }

    public static cl_context getContext() {
        return context;
    }

    public static cl_command_queue getCommandQueue() {
        return commandQueue;
    }

    public static cl_mem createBuffer(long flags, long size) {
        return CL.clCreateBuffer(context, flags, size, null, null);
    }

    public static void releaseBuffer(cl_mem buffer) {
        CL.clReleaseMemObject(buffer);
    }

    public static void enqueueWriteBuffer(cl_mem buffer, Pointer pointer, long size) {
        CL.clEnqueueWriteBuffer(commandQueue, buffer, CL.CL_TRUE, 0, size, pointer, 0, null, null);
    }

    public static void enqueueReadBuffer(cl_mem buffer, Pointer pointer, long size) {
        CL.clEnqueueReadBuffer(commandQueue, buffer, CL.CL_TRUE, 0, size, pointer, 0, null, null);
    }

    public static cl_program createProgram(String source) {
        cl_program program = CL.clCreateProgramWithSource(context, 1, new String[]{source}, null, null);
        CL.clBuildProgram(program, 0, null, null, null, null);
        return program;
    }

    public static cl_kernel createKernel(cl_program program, String kernelName) {
        return CL.clCreateKernel(program, kernelName, null);
    }

    public static void enqueueNDRangeKernel(cl_kernel kernel, long[] globalWorkSize) {
        CL.clEnqueueNDRangeKernel(commandQueue, kernel, globalWorkSize.length, null, globalWorkSize, null, 0, null, null);
    }

    public static void finish() {
        CL.clFinish(commandQueue);
    }

    public static void releaseKernel(cl_kernel kernel) {
        CL.clReleaseKernel(kernel);
    }

    public static void releaseProgram(cl_program program) {
        CL.clReleaseProgram(program);
    }

    public static void cleanup() {
        CL.clReleaseCommandQueue(commandQueue);
        CL.clReleaseContext(context);
    }
}
