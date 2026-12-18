// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import com.mojang.blaze3d.vertex.PoseStack;
import org.lwjgl.system.MemoryStack;
import yesman.epicfight.api.model.Armature;
import yesman.epicfight.api.utils.math.OpenMatrix4f;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.lwjgl.opengl.GL33C.*;

final class FeedbackProgram implements AutoCloseable {
    private final int program = glCreateProgram();
    final int output = glGenBuffers();
    private final int influences, jointRows, view, normals, color, overlay, light;
    private final OpenMatrix4f bound = new OpenMatrix4f();

    FeedbackProgram() {
        int shader = glCreateShader(GL_VERTEX_SHADER);
        try (var source = FeedbackProgram.class.getResourceAsStream("/assets/epicfight_awake/shaders/transform_feedback.vert")) {
            if (source == null) throw new IOException("Missing transform-feedback shader");
            glShaderSource(shader, new String(source.readAllBytes(), StandardCharsets.UTF_8));
            glCompileShader(shader);
            if (glGetShaderi(shader, GL_COMPILE_STATUS) == GL_FALSE) throw new IllegalStateException(glGetShaderInfoLog(shader));
            glAttachShader(program, shader);
            glTransformFeedbackVaryings(program, new CharSequence[]{"posedPosition", "packedColor", "posedUv",
                    "packedOverlay", "packedLight", "packedNormal"}, GL_INTERLEAVED_ATTRIBS);
            glLinkProgram(program);
            if (glGetProgrami(program, GL_LINK_STATUS) == GL_FALSE) throw new IllegalStateException(glGetProgramInfoLog(program));
            influences = glGetUniformLocation(program, "influences");
            jointRows = glGetUniformLocation(program, "jointRows[0]");
            view = glGetUniformLocation(program, "view");
            normals = glGetUniformLocation(program, "viewNormal");
            color = glGetUniformLocation(program, "color");
            overlay = glGetUniformLocation(program, "overlay");
            light = glGetUniformLocation(program, "light");

            int bytes = RetainedGeometry.MAX_CORNERS * BulkVertices.STRIDE;
            glBindBuffer(GL_ARRAY_BUFFER, output);
            glBufferData(GL_ARRAY_BUFFER, bytes, GL_STREAM_COPY);
            FeedbackMesh.checkAllocation(GL_ARRAY_BUFFER, bytes);
        } catch (IOException | RuntimeException error) {
            close();
            throw new IllegalStateException("Could not initialize transform-feedback skinning", error);
        } finally {
            glDeleteShader(shader);
        }
    }

    boolean capture(FeedbackMesh mesh, PoseStack.Pose pose, Armature armature, OpenMatrix4f[] matrices,
                    int color, int overlay, int light) {
        // An existing capture may own this binding. Leave its buffer range and rasterizer state alone.
        if (glGetIntegeri(GL_TRANSFORM_FEEDBACK_BUFFER_BINDING, 0) != 0 || glIsEnabled(GL_RASTERIZER_DISCARD)) return false;
        try (var stack = MemoryStack.stackPush()) {
            var rows = stack.mallocFloat(matrices.length * 12);
            for (int i = 0; i < matrices.length; i++) {
                var matrix = matrices[i];
                if (armature != null) {
                    var joint = armature.searchJointById(i);
                    if (joint == null) return false;
                    matrix = bound.load(matrix).mulBack(joint.getToOrigin());
                }
                rows.put(matrix.m00).put(matrix.m10).put(matrix.m20).put(matrix.m30);
                rows.put(matrix.m01).put(matrix.m11).put(matrix.m21).put(matrix.m31);
                rows.put(matrix.m02).put(matrix.m12).put(matrix.m22).put(matrix.m32);
            }
            int activeUnit = glGetInteger(GL_ACTIVE_TEXTURE) - GL_TEXTURE0;
            int previousTexture = glGetInteger(GL_TEXTURE_BINDING_BUFFER);
            int previousBuffer = glGetInteger(GL_TRANSFORM_FEEDBACK_BUFFER_BINDING);
            glUseProgram(program);
            glBindVertexArray(mesh.inputVao);
            glBindTexture(GL_TEXTURE_BUFFER, mesh.influenceTexture);
            glUniform1i(influences, activeUnit);
            glUniform4fv(jointRows, rows.flip());
            glUniformMatrix4fv(view, false, pose.pose().get(stack.mallocFloat(16)));
            glUniformMatrix3fv(normals, false, pose.normal().get(stack.mallocFloat(9)));
            glUniform1ui(this.color, color);
            glUniform1ui(this.overlay, overlay);
            glUniform1ui(this.light, light);
            glBindBufferBase(GL_TRANSFORM_FEEDBACK_BUFFER, 0, output);
            glEnable(GL_RASTERIZER_DISCARD);
            try {
                glBeginTransformFeedback(GL_POINTS);
                try {
                    glDrawArrays(GL_POINTS, 0, mesh.vertexCount);
                } finally {
                    glEndTransformFeedback();
                }
            } finally {
                glDisable(GL_RASTERIZER_DISCARD);
                glBindBufferBase(GL_TRANSFORM_FEEDBACK_BUFFER, 0, 0);
                glBindBuffer(GL_TRANSFORM_FEEDBACK_BUFFER, previousBuffer);
                glBindTexture(GL_TEXTURE_BUFFER, previousTexture);
            }
            return true;
        }
    }

    @Override public void close() {
        glDeleteBuffers(output);
        glDeleteProgram(program);
    }
}
