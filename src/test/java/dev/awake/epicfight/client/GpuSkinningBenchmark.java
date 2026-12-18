// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import org.lwjgl.opengl.GL;

import java.util.Arrays;

import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL43C.*;

public final class GpuSkinningBenchmark {
    private static final int CORNERS = 720;
    private static final int DRAWS = 3_200;
    private static final String WEIGHTED_POSE = """
            uniform mat4 bones[2];
            vec4 skin(vec4 p) {
                vec4 position = vec4(p.xyz, 1.0);
                return (bones[0] * position) * p.w + (bones[1] * position) * (1.0 - p.w);
            }
            """;

    private GpuSkinningBenchmark() {}

    public static void main(String[] args) throws Exception {
        boolean verifyFeedback = Arrays.asList(args).contains("--verify-feedback");
        boolean mapped = Arrays.asList(args).contains("--verify-stream") || Arrays.asList(args).contains("--compare-backends");
        if (!glfwInit()) throw new IllegalStateException("GLFW unavailable");
        try {
            glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE);
            glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, verifyFeedback ? 3 : 4);
            glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, mapped ? 4 : 3);
            glfwWindowHint(GLFW_OPENGL_PROFILE, GLFW_OPENGL_CORE_PROFILE);
            long window = glfwCreateWindow(128, 128, "Awake GPU skinning kernel", 0, 0);
            if (window == 0) throw new IllegalStateException("Unable to open the requested OpenGL context");
            try {
                glfwMakeContextCurrent(window);
                GL.createCapabilities();
                if (Arrays.asList(args).contains("--compare-backends")) BackendBenchmark.run();
                else if (Arrays.asList(args).contains("--verify-accessors")) CpuSkinningTest.verifyAccessors(true);
                else if (Arrays.asList(args).contains("--verify-stream")) StreamVerification.run();
                else if (verifyFeedback) FeedbackVerification.run();
                else run();
            } finally {
                glfwDestroyWindow(window);
            }
        } finally {
            glfwTerminate();
        }
    }

    private static void run() {
        int compute = program(false, shader(GL_COMPUTE_SHADER, "#version 430 core\n" + WEIGHTED_POSE + """
                layout(local_size_x = 64) in;
                layout(std430, binding = 0) readonly buffer Mesh { vec4 corners[]; };
                layout(std430, binding = 1) writeonly buffer Output { vec4 posed[]; };
                void main() {
                    uint i = gl_GlobalInvocationID.x;
                    if (i < corners.length()) posed[i] = skin(corners[i]);
                }
                """));
        int direct = graphics(true, WEIGHTED_POSE + "void main() { gl_Position = skin(corner); }\n");
        int passthrough = graphics(true, "void main() { gl_Position = corner; }\n");
        int mesh = glGenBuffers(), posed = glGenBuffers(), feedback = glGenBuffers();
        float[] input = new float[CORNERS * 4];
        for (int i = 0; i < CORNERS; i++) {
            input[i * 4] = ((i % 19) - 9) * 0.05F;
            input[i * 4 + 1] = ((i % 13) - 6) * 0.07F;
            input[i * 4 + 3] = (i % 9) / 8.0F;
        }
        glBindBuffer(GL_SHADER_STORAGE_BUFFER, mesh);
        glBufferData(GL_SHADER_STORAGE_BUFFER, input, GL_STATIC_DRAW);
        glBindBuffer(GL_SHADER_STORAGE_BUFFER, posed);
        glBufferData(GL_SHADER_STORAGE_BUFFER, input.length * Float.BYTES, GL_DYNAMIC_DRAW);
        glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 0, mesh);
        glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 1, posed);
        glBindBuffer(GL_TRANSFORM_FEEDBACK_BUFFER, feedback);
        glBufferData(GL_TRANSFORM_FEEDBACK_BUFFER, input.length * Float.BYTES, GL_STREAM_READ);
        glBindBufferBase(GL_TRANSFORM_FEEDBACK_BUFFER, 0, feedback);
        int meshVao = vao(mesh), posedVao = vao(posed);
        glEnable(GL_RASTERIZER_DISCARD);
        float[] palette = new float[32];
        for (int j = 0; j < 32; j += 16) palette[j] = palette[j + 5] = palette[j + 10] = palette[j + 15] = 1;
        int computeUniform = glGetUniformLocation(compute, "bones[0]");
        int vertexUniform = glGetUniformLocation(direct, "bones[0]");
        palette[12] = 0.25F;
        glUseProgram(direct);
        glUniformMatrix4fv(vertexUniform, false, palette);
        glBindVertexArray(meshVao);
        feedbackDraw();
        float[] vertex = new float[input.length], computeOutput = new float[input.length];
        glGetBufferSubData(GL_TRANSFORM_FEEDBACK_BUFFER, 0, vertex);
        dispatch(compute, computeUniform, palette);
        glMemoryBarrier(GL_BUFFER_UPDATE_BARRIER_BIT);
        glBindBuffer(GL_SHADER_STORAGE_BUFFER, posed);
        glGetBufferSubData(GL_SHADER_STORAGE_BUFFER, 0, computeOutput);
        for (int i = 0; i < vertex.length; i++) {
            if (!(Math.abs(computeOutput[i] - vertex[i]) < 0.000001F)) throw new IllegalStateException("GPU geometry differs at " + i);
        }

        Runnable computeDraw = () -> {
            dispatch(compute, computeUniform, palette);
            glUseProgram(passthrough);
            feedbackDraw();
        };
        Runnable vertexDraw = () -> {
            glUniformMatrix4fv(vertexUniform, false, palette);
            feedbackDraw();
        };
        int query = glGenQueries();
        double[] computeTimes = new double[7], vertexTimes = new double[7];
        for (int i = -2; i < computeTimes.length; i++) {
            if ((i & 1) != 0) {
                double v = time(query, direct, meshVao, vertexDraw, palette);
                double c = time(query, compute, posedVao, computeDraw, palette);
                if (i >= 0) { vertexTimes[i] = v; computeTimes[i] = c; }
            } else {
                double c = time(query, compute, posedVao, computeDraw, palette);
                double v = time(query, direct, meshVao, vertexDraw, palette);
                if (i >= 0) { vertexTimes[i] = v; computeTimes[i] = c; }
            }
        }
        if (glGetError() != GL_NO_ERROR) throw new IllegalStateException("OpenGL error during skinning kernel");
        Arrays.sort(computeTimes);
        Arrays.sort(vertexTimes);
        System.out.printf("%s, equivalent GPU positions, median GPU ns/draw: compute %.1f, vertex %.1f%n",
                glGetString(GL_RENDERER), computeTimes[3], vertexTimes[3]);
    }

    private static double time(int query, int program, int vao, Runnable draw, float[] palette) {
        glUseProgram(program);
        glBindVertexArray(vao);
        glBeginQuery(GL_TIME_ELAPSED, query);
        for (int i = 0; i < DRAWS; i++) {
            palette[12] = (i & 63) / 128.0F;
            draw.run();
        }
        glEndQuery(GL_TIME_ELAPSED);
        return glGetQueryObjectui64(query, GL_QUERY_RESULT) / (double) DRAWS;
    }

    private static void feedbackDraw() {
        glBeginTransformFeedback(GL_TRIANGLES);
        glDrawArrays(GL_TRIANGLES, 0, CORNERS);
        glEndTransformFeedback();
    }

    private static void dispatch(int program, int uniform, float[] palette) {
        glUseProgram(program);
        glUniformMatrix4fv(uniform, false, palette);
        glDispatchCompute((CORNERS + 63) / 64, 1, 1);
        glMemoryBarrier(GL_VERTEX_ATTRIB_ARRAY_BARRIER_BIT);
    }

    private static int vao(int buffer) {
        int vao = glGenVertexArrays();
        glBindVertexArray(vao);
        glBindBuffer(GL_ARRAY_BUFFER, buffer);
        glVertexAttribPointer(0, 4, GL_FLOAT, false, 4 * Float.BYTES, 0);
        glEnableVertexAttribArray(0);
        return vao;
    }

    static int graphics(boolean feedback, String body) {
        return program(feedback, shader(GL_VERTEX_SHADER, "#version 330 core\nlayout(location=0) in vec4 corner;\n" + body),
                shader(GL_FRAGMENT_SHADER, "#version 330 core\nout vec4 color; void main() { color = vec4(1.0); }\n"));
    }

    static int shader(int stage, String source) {
        int shader = glCreateShader(stage);
        glShaderSource(shader, source);
        glCompileShader(shader);
        if (glGetShaderi(shader, GL_COMPILE_STATUS) == GL_FALSE) throw new IllegalStateException(glGetShaderInfoLog(shader));
        return shader;
    }

    static int program(boolean feedback, int... shaders) {
        int program = glCreateProgram();
        for (int shader : shaders) glAttachShader(program, shader);
        if (feedback) glTransformFeedbackVaryings(program, new CharSequence[]{"gl_Position"}, GL_INTERLEAVED_ATTRIBS);
        glLinkProgram(program);
        if (glGetProgrami(program, GL_LINK_STATUS) == GL_FALSE) throw new IllegalStateException(glGetProgramInfoLog(program));
        for (int shader : shaders) glDeleteShader(shader);
        return program;
    }
}
