# Consumer rules for :core. kotlinx-serialization, Room and Play services ship their own R8 rules.
# Note models are (de)serialized by generated serializers: keep their names stable for the JSON
# that travels between phone and watch.
-keep,includedescriptorclasses class app.quire.core.model.** { *; }
