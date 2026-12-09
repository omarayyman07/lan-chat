// The same two protocols as the server, for the browser. Each one turns
// (type, fields) into text and back.
const Protocols = {
  json: {
    name: 'json',
    encode(type, fields) {
      return JSON.stringify({ type, ...fields });
    },
    decode(text) {
      const { type, ...fields } = JSON.parse(text);
      return { type, fields };
    },
  },

  // CHTP: "CHTP/1 TYPE" then name:length:value lines
  chtp: {
    name: 'chtp',
    encode(type, fields) {
      let text = 'CHTP/1 ' + type + '\n';
      for (const [name, value] of Object.entries(fields)) {
        text += name + ':' + value.length + ':' + value + '\n';
      }
      return text;
    },
    decode(text) {
      const headerEnd = text.indexOf('\n');
      const type = text.slice('CHTP/1 '.length, headerEnd);
      const fields = {};
      let pos = headerEnd + 1;
      while (pos < text.length) {
        const colon1 = text.indexOf(':', pos);
        const colon2 = text.indexOf(':', colon1 + 1);
        const name = text.slice(pos, colon1);
        const length = Number(text.slice(colon1 + 1, colon2));
        // take exactly length characters, so ":" and new lines in a message are fine
        fields[name] = text.slice(colon2 + 1, colon2 + 1 + length);
        pos = colon2 + 1 + length + 1;
      }
      return { type, fields };
    },
  },
};
