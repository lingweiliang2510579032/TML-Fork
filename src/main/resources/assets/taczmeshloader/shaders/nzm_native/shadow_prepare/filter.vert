#version 400 core
flat out uint InputTriangle;
void main() { InputTriangle=uint(gl_VertexID);gl_Position=vec4(0,0,0,1); }
