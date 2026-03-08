cmake_minimum_required(VERSION 3.16)
project(storage_node CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Strict flags applied only to our own targets (not third-party deps)
set(OUR_COMPILE_OPTIONS -Wall -Wextra -Werror)

# -------------------------------------------------------------------------
# Dependencies via FetchContent
# -------------------------------------------------------------------------
include(FetchContent)

# Google Test
FetchContent_Declare(
    googletest
    GIT_REPOSITORY https://github.com/google/googletest.git
    GIT_TAG        v1.14.0
)
set(gtest_force_shared_crt ON CACHE BOOL "" FORCE)
FetchContent_MakeAvailable(googletest)

# RapidCheck (property-based testing) — enable gtest extras
FetchContent_Declare(
    rapidcheck
    GIT_REPOSITORY https://github.com/emil-e/rapidcheck.git
    GIT_TAG        master
)
set(RC_ENABLE_GTEST ON CACHE BOOL "" FORCE)
FetchContent_MakeAvailable(rapidcheck)

# -------------------------------------------------------------------------
# System packages: OpenSSL, zlib, gRPC (brings in Protobuf transitively)
# -------------------------------------------------------------------------
find_package(OpenSSL REQUIRED)
find_package(ZLIB REQUIRED)

# Find gRPC — prefer CMake config (macOS Homebrew, vcpkg, self-built);
# fall back to pkg-config (Ubuntu apt packages).
find_package(gRPC CONFIG QUIET)
if(gRPC_FOUND)
    set(GRPC_LIBRARIES gRPC::grpc++ gRPC::grpc++_reflection)
    find_program(gRPC_CPP_PLUGIN_EXECUTABLE grpc_cpp_plugin REQUIRED)
    # Protobuf is available via gRPC's transitive dependency
    find_package(Protobuf REQUIRED)
else()
    # pkg-config fallback (Ubuntu 22.04 apt packages)
    find_package(PkgConfig REQUIRED)
    pkg_check_modules(GRPC REQUIRED grpc++)
    pkg_check_modules(PROTOBUF REQUIRED protobuf)
    find_program(gRPC_CPP_PLUGIN_EXECUTABLE grpc_cpp_plugin REQUIRED)
    find_program(Protobuf_PROTOC_EXECUTABLE protoc REQUIRED)

    # Create imported targets to match the CMake-config interface
    add_library(grpc++_imported INTERFACE)
    target_include_directories(grpc++_imported INTERFACE ${GRPC_INCLUDE_DIRS})
    target_link_libraries(grpc++_imported INTERFACE ${GRPC_LINK_LIBRARIES})
    add_library(gRPC::grpc++ ALIAS grpc++_imported)

    add_library(grpc++_reflection_imported INTERFACE)
    target_link_libraries(grpc++_reflection_imported INTERFACE grpc++_reflection)
    add_library(gRPC::grpc++_reflection ALIAS grpc++_reflection_imported)

    set(GRPC_LIBRARIES gRPC::grpc++ gRPC::grpc++_reflection)
    set(Protobuf_INCLUDE_DIRS ${PROTOBUF_INCLUDE_DIRS})
    set(Protobuf_LIBRARIES ${PROTOBUF_LINK_LIBRARIES})
endif()

message(STATUS "Protobuf version:  ${Protobuf_VERSION}")
message(STATUS "Protobuf include:  ${Protobuf_INCLUDE_DIRS}")
message(STATUS "protoc:            ${Protobuf_PROTOC_EXECUTABLE}")
message(STATUS "grpc_cpp_plugin:   ${gRPC_CPP_PLUGIN_EXECUTABLE}")

# -------------------------------------------------------------------------
# Proto code generation
# -------------------------------------------------------------------------
set(PROTO_FILE    "${CMAKE_SOURCE_DIR}/../proto/storage_node.proto")
set(PROTO_OUT_DIR "${CMAKE_CURRENT_BINARY_DIR}/proto_gen")
file(MAKE_DIRECTORY ${PROTO_OUT_DIR})

get_filename_component(PROTO_NAME "${PROTO_FILE}" NAME_WE)
set(PROTO_SRCS
    "${PROTO_OUT_DIR}/${PROTO_NAME}.pb.cc"
    "${PROTO_OUT_DIR}/${PROTO_NAME}.grpc.pb.cc"
)
set(PROTO_HDRS
    "${PROTO_OUT_DIR}/${PROTO_NAME}.pb.h"
    "${PROTO_OUT_DIR}/${PROTO_NAME}.grpc.pb.h"
)

add_custom_command(
    OUTPUT  ${PROTO_SRCS} ${PROTO_HDRS}
    COMMAND ${Protobuf_PROTOC_EXECUTABLE}
            --cpp_out=${PROTO_OUT_DIR}
            --grpc_out=${PROTO_OUT_DIR}
            --plugin=protoc-gen-grpc=${gRPC_CPP_PLUGIN_EXECUTABLE}
            --proto_path=${CMAKE_SOURCE_DIR}/../proto
            ${PROTO_FILE}
    DEPENDS ${PROTO_FILE}
    COMMENT "Generating C++ and gRPC stubs from ${PROTO_FILE}"
)

# -------------------------------------------------------------------------
# storage_engine_lib — core library
# -------------------------------------------------------------------------
add_library(storage_engine_lib STATIC
    src/crypto/EncryptionManager.cpp
    src/model/Types.cpp
    src/model/WalEntry.cpp
    src/model/ItemResult.cpp
    src/model/SortKeyRange.cpp
    src/model/StorageNodeStatus.cpp
    src/wal/WalSerializer.cpp
    src/wal/WriteAheadLog.cpp
    src/btree/BTreeStore.cpp
    src/recovery/CrashRecoveryManager.cpp
    src/grpc/StatusReporter.cpp
    src/grpc/StorageNodeServiceImpl.cpp
    src/pagefile/PageManager.cpp
    src/pagefile/BufferPool.cpp
    ${PROTO_SRCS}
)

target_include_directories(storage_engine_lib PUBLIC
    ${CMAKE_CURRENT_SOURCE_DIR}/src
    ${PROTO_OUT_DIR}
    ${Protobuf_INCLUDE_DIRS}
)

target_link_libraries(storage_engine_lib PUBLIC
    OpenSSL::SSL
    OpenSSL::Crypto
    ${Protobuf_LIBRARIES}
    ZLIB::ZLIB
    ${GRPC_LIBRARIES}
)

target_compile_options(storage_engine_lib PRIVATE ${OUR_COMPILE_OPTIONS})

# -------------------------------------------------------------------------
# storage_node_tests — test executable
# -------------------------------------------------------------------------
add_executable(storage_node_tests
    test/crypto_test.cpp
    test/wal_test.cpp
    test/btree_test.cpp
    test/recovery_test.cpp
    test/integration_test.cpp
    test/page_manager_test.cpp
    test/buffer_pool_test.cpp
)

target_include_directories(storage_node_tests PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}/src
    ${PROTO_OUT_DIR}
    ${Protobuf_INCLUDE_DIRS}
    ${rapidcheck_SOURCE_DIR}/extras/gtest/include
)

target_link_libraries(storage_node_tests PRIVATE
    storage_engine_lib
    GTest::gtest_main
    rapidcheck
)

target_compile_options(storage_node_tests PRIVATE ${OUR_COMPILE_OPTIONS})

include(GoogleTest)
# Use DISCOVERY_MODE=PRE_TEST to avoid running the binary at configure/link time
gtest_discover_tests(storage_node_tests DISCOVERY_MODE PRE_TEST)

# -------------------------------------------------------------------------
# storage_node — server executable
# -------------------------------------------------------------------------
add_executable(storage_node
    src/main.cpp
)

target_include_directories(storage_node PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}/src
    ${PROTO_OUT_DIR}
    ${Protobuf_INCLUDE_DIRS}
)

target_link_libraries(storage_node PRIVATE
    storage_engine_lib
)

target_compile_options(storage_node PRIVATE ${OUR_COMPILE_OPTIONS})
