#!/usr/bin/env python3
"""Make the MOSS codec attention cache dimensions dynamic."""
import argparse
import re

import onnx


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("input", help="original ONNX graph")
    parser.add_argument("output", help="output ONNX graph")
    args = parser.parse_args()
    model = onnx.load(args.input, load_external_data=False)
    for value in list(model.graph.input) + list(model.graph.output):
        match = re.search(r"attn_cached_(keys|values|positions)_(?:out_)?(\d+)", value.name)
        if match:
            dim = value.type.tensor_type.shape.dim[1 if match[1] == "positions" else 2]
            dim.ClearField("dim_value")
            dim.dim_param = ("out" if "_out_" in value.name else "past") + match[2]
    del model.graph.value_info[:]
    onnx.save(model, args.output)


if __name__ == "__main__":
    main()
