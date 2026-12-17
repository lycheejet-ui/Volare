# Model artifacts

Versioned source describes model structure and feature definitions. Locally trained user parameters belong under models/personal/, which is ignored by Git. The phase 0 candidate-v2 export contains only NumPy arrays and feature-version metadata: a 4-feature pairwise Logistic model (4 parameters) and a 4→8→1 pairwise MLP (49 parameters). The files are personal model data, stay on this machine, and are not packaged into the Android app. The MLP did not beat Rime in the chronological test; its artifact is for reproducible research only.
