package usb.widget;

import com.google.gson.annotations.Expose;
import com.google.gson.annotations.SerializedName;

import java.util.List;

public class Resolutions {

    @SerializedName("formats")
    @Expose
    private List<Format> formats = null;

    public List<Format> getFormats() {
        return formats;
    }

    public void setFormats(List<Format> formats) {
        this.formats = formats;
    }

    public class Format {

        @SerializedName("index")
        @Expose
        private Integer index;
        @SerializedName("type")
        @Expose
        private Integer type;
        @SerializedName("default")
        @Expose
        private Integer _default;
        @SerializedName("size")
        @Expose
        private List<String> size = null;

        public Integer getIndex() {
            return index;
        }

        public void setIndex(Integer index) {
            this.index = index;
        }

        public Integer getType() {
            return type;
        }

        public void setType(Integer type) {
            this.type = type;
        }

        public Integer getDefault() {
            return _default;
        }

        public void setDefault(Integer _default) {
            this._default = _default;
        }

        public List<String> getSize() {
            return size;
        }

        public void setSize(List<String> size) {
            this.size = size;
        }

    }

}
