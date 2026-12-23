final class ProductNames {
    static String of(int c) {
        if (c >= 16 && c <= 21) return "Base Reflectivity";
        if (c >= 22 && c <= 27) return "Base Velocity";
        if (c >= 28 && c <= 30) return "Base Spectrum Width";
        if (c >= 35 && c <= 38) return "Composite Reflectivity";
        if (c >= 63 && c <= 67 || c == 89 || c == 90) return "Layer Composite Reflectivity";
        if (c >= 95 && c <= 98) return "Composite Reflectivity Edited for AP";
        switch (c) {
            case 2: return "General Status Message";
            case 31: return "User Selectable Precipitation";
            case 32: return "Digital Hybrid Scan Reflectivity";
            case 33: return "Hybrid Scan Reflectivity";
            case 34: return "Clutter Filter Control";
            case 41: return "Echo Tops";
            case 48: return "VAD Wind Profile";
            case 50: return "Cross Section Reflectivity";
            case 51: return "Cross Section Velocity";
            case 55: case 56: return "Storm Relative Velocity";
            case 57: return "Vertically Integrated Liquid";
            case 58: return "Storm Tracking Information";
            case 59: return "Maximum Expected Hail Size";
            case 61: return "Tornado Vortex Signature";
            case 62: return "Storm Structure";
            case 74: return "Radar Coded Message";
            case 75: return "Free Text Message";
            case 78: return "One Hour Rainfall";
            case 79: return "Three Hour Rainfall";
            case 80: return "Storm Total Rainfall";
            case 81: return "Digital Precipitation Array";
            case 82: return "Supplemental Precipitation Data";
            case 93: case 99: case 154: case 182: case 183: return "Digital / TDWR Velocity";
            case 94: case 153: case 180: case 181: case 186: case 187: return "Digital / TDWR Reflectivity";
            case 134: return "Digital VIL";
            case 135: return "Enhanced Echo Tops";
            case 138: return "Digital Storm Total Precipitation";
            case 141: return "Mesocyclone Detection";
            case 159: return "Digital Differential Reflectivity";
            case 161: return "Digital Correlation Coefficient";
            case 163: return "Digital Specific Differential Phase";
            case 165: return "Digital Hydrometeor Classification";
            case 166: return "Melting Layer";
            case 169: case 170: case 171: case 172: case 173: case 174: case 175: return "Dual-Pol Precipitation Accumulation";
            case 176: return "Digital Precipitation Rate";
            case 177: return "Hybrid Hydrometeor Classification";
            default: return "Product " + c;
        }
    }
}
