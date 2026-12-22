cmake_minimum_required(VERSION 3.22.1)
project(interdesk_jni C)

add_library(interdesk_jni SHARED
    interdesk_jni.c
)

target_include_directories(interdesk_jni PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}
)

target_compile_options(interdesk_jni PRIVATE
    -Wall
    -Wextra
    -Wno-unused-parameter
    -O2
)

# Android 15/16 (API 35/36) 16KB ELF page-size alignment compliance
target_link_options(interdesk_jni PRIVATE
    "-Wl,-z,max-page-size=16384"
)

find_library(log-lib log)

target_link_libraries(interdesk_jni
    ${log-lib}
    dl
)
