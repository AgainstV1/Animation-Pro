cmake_minimum_required(VERSION 3.22)
project(AnimationProNative LANGUAGES CXX)

option(BUILD_ANDROID "Build Android JNI shared library instead of host CLI/tests" OFF)
option(ANIMPRO_BUILD_TESTS "Build doctest host test suite when BUILD_ANDROID=OFF" ON)
option(ANIMPRO_WARNINGS_AS_ERRORS "Treat warnings as errors on Animation Pro targets" OFF)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)
set(CMAKE_EXPORT_COMPILE_COMMANDS ON)

function(animpro_apply_warnings target_name)
    target_compile_options(${target_name} PRIVATE
        -Wall -Wextra -Wpedantic
    )
    if(ANIMPRO_WARNINGS_AS_ERRORS)
        target_compile_options(${target_name} PRIVATE -Werror)
    endif()
endfunction()

# ---- Pure C++20 Core Engine (zero Android/GL dependencies) ----
add_library(animpro_core STATIC
    core/src/math/math_util.cpp
    core/src/math/mat4.cpp
    core/src/math/quat.cpp
    core/src/math/transform.cpp
    core/src/math/color.cpp
    core/src/scene/naming.cpp
    core/src/scene/scene.cpp
    core/src/scene/apro_io.cpp
    core/src/scene/command_dispatcher.cpp
    core/src/scene/animpro_engine_c.cpp
)

set_target_properties(animpro_core PROPERTIES
    POSITION_INDEPENDENT_CODE ON
    CXX_VISIBILITY_PRESET hidden
    VISIBILITY_INLINES_HIDDEN ON
)

target_include_directories(animpro_core
    PUBLIC
        ${CMAKE_CURRENT_SOURCE_DIR}/core/include
    PRIVATE
        ${CMAKE_CURRENT_SOURCE_DIR}/core/src
)

target_include_directories(animpro_core SYSTEM
    PRIVATE
        ${CMAKE_CURRENT_SOURCE_DIR}/third_party
)

target_compile_definitions(animpro_core PRIVATE ANIMPRO_BUILD_CORE=1)
if(BUILD_ANDROID)
    target_compile_definitions(animpro_core PUBLIC ANIMPRO_SHARED_EXPORTS=1)
endif()

animpro_apply_warnings(animpro_core)

if(BUILD_ANDROID)
    find_library(LOG_LIB log REQUIRED)
    find_library(ANDROID_LIB android REQUIRED)

    add_library(animpro_jni SHARED
        jni/animpro_jni.cpp
    )

    target_link_libraries(animpro_jni
        PRIVATE
            animpro_core
            ${LOG_LIB}
            ${ANDROID_LIB}
    )

    target_compile_definitions(animpro_jni PRIVATE ANIMPRO_SHARED_EXPORTS=1)

    target_link_options(animpro_jni PRIVATE
        "-Wl,-z,max-page-size=16384"
        "-Wl,-z,common-page-size=16384"
    )

    animpro_apply_warnings(animpro_jni)
else()
    add_executable(animpro_cli
        cli/main.cpp
    )
    target_link_libraries(animpro_cli PRIVATE animpro_core)
    target_include_directories(animpro_cli SYSTEM PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/third_party)
    animpro_apply_warnings(animpro_cli)

    if(ANIMPRO_BUILD_TESTS)
        enable_testing()

        add_executable(animpro_tests
            tests/test_main.cpp
            tests/test_math.cpp
            tests/test_scene.cpp
            tests/test_apro_io.cpp
            tests/test_commands.cpp
            tests/test_c_abi.cpp
        )
        target_link_libraries(animpro_tests PRIVATE animpro_core)
        target_include_directories(animpro_tests
            PRIVATE
                ${CMAKE_CURRENT_SOURCE_DIR}/core/include
                ${CMAKE_CURRENT_SOURCE_DIR}/core/src
        )
        target_include_directories(animpro_tests SYSTEM
            PRIVATE
                ${CMAKE_CURRENT_SOURCE_DIR}/third_party
        )
        target_compile_definitions(animpro_tests PRIVATE
            ANIMPRO_TEST_FIXTURES_DIR="${CMAKE_CURRENT_SOURCE_DIR}/tests/fixtures"
            ANIMPRO_CLI_PATH="$<TARGET_FILE:animpro_cli>"
        )
        animpro_apply_warnings(animpro_tests)

        add_test(NAME animpro_unit_tests COMMAND animpro_tests)

        add_test(
            NAME animpro_cli_smoke
            COMMAND animpro_cli
                --in ${CMAKE_CURRENT_SOURCE_DIR}/tests/fixtures/basic_scene.apro
                --commands ${CMAKE_CURRENT_SOURCE_DIR}/tests/fixtures/m1_smoke.jsonl
                --out ${CMAKE_CURRENT_BINARY_DIR}/cli_smoke_out.apro
                --summary
        )
    endif()
endif()
