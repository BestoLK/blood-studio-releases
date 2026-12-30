cmake_minimum_required(VERSION 3.22.1)
project(bloodpty C)

add_library(bloodpty SHARED bloodpty.c)
target_compile_options(bloodpty PRIVATE -Wall -Wextra -O2)
