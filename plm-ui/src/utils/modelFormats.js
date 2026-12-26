/** Formats that ModelViewer can draw. Native CAD formats such as SLDPRT need licensed software. */
export const MODEL_FORMATS = ['GLB', 'GLTF', 'OBJ', 'STL', 'STEP', 'STP', 'IGES', 'IGS', 'BREP']

/** Formats that go through the geometry kernel, with the name of its reader. */
export const KERNEL_FORMATS = { STEP: 'STEP', STP: 'STEP', IGES: 'IGES', IGS: 'IGES', BREP: 'BREP' }
